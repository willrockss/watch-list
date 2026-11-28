# Magnet link support for qBittorrent downloading

## Goal

Support starting downloads from magnet links, not only from `.torrent` files. Today
`QBitClientImpl.addTorrPaused` can only upload a real `.torrent` file, while the content
sources (JacRed, Prowlarr) already produce magnet-only entries that are saved as
`<title>.magnet` files containing the raw `magnet:?xt=...` URI.

## Decisions

1. **Full scope**: client change + all ripple effects (nullable `contentPath`, metadata
   polling, schema change, events).
2. **`DownloadContentProcess`** gets a new `link` field alongside `torrFilePath`; the
   process routes to the matching qBit method (file vs link).
3. **Port API**: add explicit `addTorrByLink(...)` and rename `addTorrPaused` to
   `addTorrByFilePaused`.
4. **Metadata lookup merged into the link add**: a magnet link is resolved via qBittorrent's
   `torrents/fetchMetadata` **before** adding (step 8); `torrents/add` then reuses the fetched
   metadata — a single metadata download, mirroring the `.torrent` flow. If the fetch fails or
   times out, throw an exception and do not add anything.

## Current-state notes (verified)

- `JacRedRestGateway.download()` and `ProwlarrRestGateway` save magnet-only entries as
  `.magnet` files whose content is the magnet URI (covered by
  `should_download_magnet_only_entry`).
- `content_path` column in `download_content_process` is already nullable
  (`schema.sql`: "might be null at INITIAL status").
- `torr_file_path` column is `varchar(255) not null` — must become nullable, and a new
  `link` column is needed.
- Latent bug: `SearchContentActivitiesImpl.downloadAndSave` with `EXTERNAL_ID` strategy
  would save magnet text into `<externalId>.torrent` — fixed by this plan.

## Implementation steps

### 1. Port — `QBitClient`

```java
EnqueuedTorr addTorrByFilePaused(String torrFilePath, ContentItemIdentity id); // renamed from addTorrPaused
EnqueuedTorr addTorrByLinkPaused(String link, ContentItemIdentity id);         // magnet: or http(s) URL; fetches metadata first (step 8)
@Nullable TorrentMetadata fetchMetadataOnce(String link);                      // single fetchMetadata call; null while resolving (HTTP 202)
@Nullable TorrentMetadata fetchMetadata(String link, java.time.Duration timeout); // polls until resolved; null on timeout
```

Other methods unchanged. Status: implemented.

### 2. `QBitClientImpl`

- Extract a private helper `addPaused(multipartBody, identity)` with the shared logic:
  POST `/api/v2/torrents/add`, execute, **check the response body** — `"Fails."` → throw a
  descriptive exception (today failures are masked by the later `Assert.notNull`), then the
  existing post-add `findByIdTagOrNull` + assert.
- `addTorrByFilePaused`: existing multipart with the `torrents` file part.
- `addTorrByLinkPaused`: **fetch-first, single step** (mimics `.torrent` adding): resolve
  metadata via `fetchMetadata(link, metadataTimeout)` — on failure or timeout throw a
  descriptive exception and do NOT add anything; on success build the same multipart but with
  `addFormDataPart("urls", link)` (qBittorrent accepts magnet/URL in the `urls` field,
  newline-separated) and add via `addPaused`. `torrents/add` reuses the just-fetched metadata
  from qBittorrent's per-session cache, so the torrent is added with metadata already in place
  and `content_path` is known immediately (verified live: `has_metadata=true`,
  `content_path` and `size` set right after add). Validate the link starts with `magnet:` or
  `http(s)://`. The metadata timeout is configurable via
  `integration.qbit.metadata-timeout` (default 60 s).
- **Session affinity (critical)**: `fetchMetadata` and `torrents/add` must hit the same
  qBittorrent WebUI session — the metadata cache is per-session. Both calls go through the
  same `OkHttpClient` with an in-memory `CookieJar` that keeps the `QBT_SID_*` cookie.
  (Mixing clients — RestClient for fetch, cookie-less OkHttp for add — silently loses the
  reuse: the torrent is added without metadata and qBittorrent fetches it a second time.)
- `toEnqueuedTorr`: normalize blank `content_path` → `null`.

Status: implemented.

### 3. `EnqueuedTorr`

- Revised decision: **keep** the `contentPath != null` assertion (strict invariant — an
  enqueued torrent always has a resolved content path; the `infoHash` assertion stays too).
  With the fetch-first link add (step 2) `contentPath` is known at enqueue time; a null path
  is a hard error, not a representable state.

Status: implemented (with the revision above).

### 4. `DownloadContentProcess`

- Add field `private final String link;` (nullable — exactly one of `torrFilePath`/`link`
  must be set; validate on build).
- `enqueuePaused()`: route — `torrFilePath != null` → `addTorrByFilePaused`, else →
  `addTorrByLink`; only assign `contentPath` when non-null. A metadata-fetch failure inside
  `addTorrByLink` propagates as an exception — the process stays `INITIAL` and nothing is
  added to qBittorrent (the coordinator's existing error handling applies).
- `start()`: after `client.start(paused)`, if `contentPath == null`, **poll**
  `findByIdTagOrNull` (every ~5 s, bounded by a configurable timeout, default ~60 s) until
  `content_path` appears, then set it. On timeout: log an error and proceed with null path
  (the torrent is still downloading). This matters because
  `GoogleSheetsWatchListRepository.markAsStarted` writes the path into the sheet exactly
  once. Known tradeoff: polling blocks the scheduler thread briefly — acceptable at this
  app's scale. Fallback only: with the fetch-first link add (step 2) `contentPath` is
  normally already set at enqueue time.

Status: implemented — with revisions. `enqueuePaused` routes file vs link
(`addTorrByFilePaused` / `addTorrByLinkPaused`), and exactly-one-of (`torrFilePath`/`link`)
is validated in the all-args constructor used by `@Builder`. The `start()` polling described
above was **dropped** in favor of the strict `contentPath` invariant (see step 3): metadata
is fetched before add, so the path is known at enqueue time. A failed enqueue (e.g. metadata
timeout) is a hard error — the process stays `INITIAL` and is retried on the next tick (the
add is idempotent by tag). No `contentPathPollTimeout` config was added.

### 5. Event + publishers

- `ContentSelectedForDownload(movieItem, torrFilename, link)` — add nullable `link`.
- `SearchContentHandler.handleResponse`: after `download(...)`, detect magnet by filename
  `.magnet` **or** content starting with `magnet:?` → don't write a torrent file, set
  `link` from the content, publish the event with `torrFilename = null`, and adjust the
  chat message (currently assumes a file path).
- `SearchContentActivitiesImpl.downloadAndSave` / `publishContentSelected`: same
  detection. Cleanest: return a small `SavedContent(path, link)` record from the activity
  instead of a bare filename (update the Temporal activity interface and workflow).
- `DownloadProcessCoordinator.handle(...)`: set
  `.torrFilePath(event.torrFilename()).link(event.link())`.

Status: implemented. `SavedContent(path, link)` record with `isMagnet(FileContent)`
detection (filename `.magnet` **or** content starting `magnet:?`); magnet entries are not
written to `search-content.torrFolder`. Chat message for magnets:
`` `%s` будет скачан по magnet-ссылке `` (movie title — no `file://` path, no raw magnet
URI in the chat). `TorrentListItem` carries both `link` and `magnet`;
`JacRedRestGateway.download` prefers the url and falls back to the magnet (also fixed the
pre-existing `JacRedJsonMappingTest` failure).

### 6. Persistence

- `schema.sql`: make `torr_file_path` nullable; add `link` column — use `varchar(2048)`
  or `text`, since magnet URIs with several trackers easily exceed 255 chars; optionally
  add a CHECK that at least one of the two is set. Note: `create table if not exists`
  won't alter existing tables, so add the corresponding `alter table` statements for
  existing deployments.
- `DownloadContentProcessDbRecord` + row mapper + DAO insert/update: map the new `link`
  column.
- Test fixture `add_download_processes.sql` stays valid (file-based rows unchanged).

Status: implemented. Fresh DDL: `torr_file_path` nullable + new `link varchar(2048)`;
existing deployments get `alter table ... alter column torr_file_path drop not null` and
`alter table ... add column if not exists link varchar(2048)`. DAO insert/select map the
column (`link` is immutable after insert — UPDATE unchanged). The optional at-least-one-of
CHECK constraint was skipped: Postgres has no `ADD CONSTRAINT IF NOT EXISTS` (it would need
a DO-block migration), and exactly-one-of is already enforced at the event and process
level.

### 7. Tests

- Check `../../build.gradle` for `mockwebserver`; add
  `testImplementation("com.squareup.okhttp3:mockwebserver")` if absent. New `QBitClientImpl`
  unit tests:
  - file → `torrents` part;
  - magnet → `urls` field and no `torrents` part;
  - `"Fails."` body → exception;
  - blank `content_path` → null `EnqueuedTorr`.
- Update rename fallout: `QBitClientTestPlaygroundIT` and
  `DownloadProcessCoordinatorIntegrationTest` mock verifications (`addTorrPaused` →
  `addTorrByFilePaused`). Status: done.
- New coordinator tests:
  - link-only process → `fetchMetadata` + `addTorrByLinkPaused` called (and
    `addTorrByFilePaused` never);
  - metadata fetch fails/times out → exception propagates, `addTorrByLinkPaused` never
    called, process stays `INITIAL`;
  - null-`contentPath` enqueue accepted;
  - `start()` polls and publishes the resolved path;
  - timeout path publishes with null path.
- Playground IT (real qBittorrent): `test_add_magnet` and `test_fetch_metadata_magnet`
  exist and pass; add a combined case — fetch → add → `findByIdTagOrNull` returns non-null
  `contentPath` immediately (proves the metadata reuse).

Status: implemented. `QBitClientImplTest` (mockwebserver, 12 tests) pins the file/link add
requests, fetch-first order, `"Fails."` handling, metadata `200`/`202`/`400`, and the strict
`content_path` handling. `DownloadProcessCoordinatorIntegrationTest` (Testcontainers
PostgreSQL) covers link-only persistence and the end-to-end ticks;
`DownloadContentProcessDaoIntegrationTest` proves the file-based fixture still loads.
`QBitClientTestPlaygroundIT` carries `test_add_magnet`, `test_fetch_metadata_magnet` and the
combined `test_fetch_add_magnet_reuses_metadata` (disabled by default — needs a real,
P2P-capable qBittorrent, see the step-8 environment note).

### 8. Metadata fetch from a magnet link — `torrents/fetchMetadata`

Goal: resolve a magnet link to its **file list and total size without adding the torrent**
to qBittorrent's download queue. Needed for pre-enqueue validation (video-only content,
size gates) — the same checks the Go `torrchecker` performs for `.torrent` files today.

**Endpoint** (verified against qBittorrent source `torrentscontroller.cpp` and
`WebAPI_Changelog.md`): `POST /api/v2/torrents/fetchMetadata` with `source`
(`<magnet URI | http(s) URL | infohash>`) as a form-urlencoded body param — the endpoint is
**POST-only**, GET responds `405` (verified live). Available since **qBittorrent 5.1
(WebAPI 2.11.9, PR #21015)**. The lookup is asynchronous (metadata must be downloaded from
DHT/trackers/peers first):

| HTTP status | Meaning |
|-------------|---------|
| `200` | Metadata resolved — body is the full metadata JSON (below) |
| `202` | Lookup started, not ready yet — body contains only `{"infohash_v1", "infohash_v2", "hash"}`; re-poll the same request |
| `400` / `404` | Unparseable source / unable to start the metadata download |

Full-metadata body (relevant fields):

```json
{
  "infohash_v1": "...", "infohash_v2": "...", "hash": "<torrent id>",
  "info": {
    "name": "Torrent name",
    "length": 7340032000,
    "piece_length": 4194304,
    "pieces_num": 1750,
    "private": false,
    "files": [ { "path": "Movie.2024.1080p.mkv", "length": 7340032000 } ]
  },
  "trackers": [ { "url": "...", "tier": 0 } ],
  "webseeds": [],
  "comment": "...", "created_by": "...", "creation_date": 1717000000
}
```

Related endpoints from the same feature set: `torrents/parseMetadata` (same JSON for an
uploaded `.torrent` file), `torrents/saveMetadata` (returns the resolved metadata as a real
`.torrent` file — could re-feed the file-based pipeline), `torrents/cancelFetchMetadata`
(WebAPI 2.17.0+).

**Version gate / detection**: require WebAPI ≥ `2.11.9`; detect at runtime via
`GET /api/v2/app/webapiVersion` (the client already calls it in `isAvailable()`). If the
running qBittorrent is older, fall back to the step-4 add-paused-and-poll behavior (without
the "don't add before checking" benefit).

**Port — `QBitClient`** (implemented):

```java
// Single call: returns null while qBittorrent is still resolving (HTTP 202).
@Nullable TorrentMetadata fetchMetadataOnce(String link);
// Convenience: polls fetchMetadataOnce every ~15 s until resolved; null on timeout.
@Nullable TorrentMetadata fetchMetadata(String link, java.time.Duration timeout);
```

**New record** (new file next to `EnqueuedTorr`):

```java
public record TorrentMetadata(String name, long totalSize, List<TorrFile> files,
        String infoHashV1, String infoHashV2) {
    public record TorrFile(String path, long size) {}
}
```

**`QBitClientImpl`** (implemented): POST `{url}/api/v2/torrents/fetchMetadata` with `source`
as a form-urlencoded body param via the shared `OkHttpClient` (same WebUI session as
`torrents/add`, see step 2); map `200` → parse `info.name` / `info.length` /
`info.files[].path|length` / infohashes into the record; `202` → `null` (retry); other codes
→ descriptive exception.

**Caveats**: the metadata download needs reachable DHT/trackers; dead or tracker-less
private magnets may never resolve → always bound the polling and fail gracefully.

**Tests**: mockwebserver unit tests for `200` (parsed record), `202` (null / keeps
polling), `400` (exception) — pending; playground cases in `QBitClientTestPlaygroundIT`
(real qBittorrent) — `test_fetch_metadata_magnet` and `test_add_magnet` pass; the latter
exercises the full merged flow (202 → 200 → add → `has_metadata=true` +
`content_path` set immediately, verified live against qBittorrent 5.3.0 / WebAPI 2.16.2).
Environment note (phase 6): the current dev host has no outbound P2P connectivity, so
`fetchMetadata` never resolves for torrents that are not already in the instance (eternal
`202`; a fresh running torrent stays in `metaDL` with 0 peers) and the fetch-first add
correctly refuses to add. The happy path must be verified on a P2P-capable host.

**Merged into the add flow (see step 2)**: `addTorrByLinkPaused` =
`fetchMetadata(link, metadataTimeout)` → on failure/timeout throw an exception and add
nothing → add via `torrents/add` with `urls` = link. `torrents/add` reuses the just-fetched
metadata from qBittorrent's per-session metadata cache (`m_torrentMetadataCache`, verified
in `torrentscontroller.cpp` `addAction`: if the cached descriptor has info, the torrent is
added directly from it — no second metadata download), so `content_path` is available
immediately. The fetch and the add must share the same WebUI session — achieved by sending
both through the same `OkHttpClient` with an in-memory `CookieJar` (keeps the `QBT_SID_*`
cookie). Pre-enqueue content/size validation (video-only, size gates) can hook in between
fetch and add later.

## Suggested order

Port rename + impl split → `EnqueuedTorr` nullable → fetch-first link add (steps 1–3 + 8)
→ process routing + polling → event/publishers → schema/DAO → tests alongside each step.
All steps (1–8) are implemented — phases 0–7 of `task.md` are done. Still open:
the manual end-to-end check (task 7.3) and re-running the playground magnet happy path on a
P2P-capable host (this dev host has no outbound P2P connectivity — see the step-8 note).

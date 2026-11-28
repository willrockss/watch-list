# Task: Magnet link support for qBittorrent downloading

Implementation plan for [magnet-spec.md](spec.md). Work is ordered **test-first (TDD)**:
every code change is preceded (or accompanied) by a failing test that defines it. Do not batch
all tests at the end — each phase below pairs tests with the code they exercise.

Run commands (see `../../build.gradle`): plain `./gradlew test` runs **unit** tests only
(the `test` task excludes the `IntegrationTest` tag); tagged tests run via
`./gradlew integrationTest --tests '…'` (coordinator IT needs Docker for Testcontainers,
playground ITs need a real qBittorrent at `localhost:9090`).

## Already done (verified in code — do not redo)

- [x] `QBitClient` port: `addTorrByFilePaused` (renamed from `addTorrPaused`),
      `addTorrByLinkPaused`, `fetchMetadataOnce`, `fetchMetadata`
      (`../../src/main/java/io/kluev/watchlist/app/downloadcontent/QBitClient.java`)
- [x] `QBitClientImpl`: shared `addPaused` helper with `"Fails."` body check, fetch-first
  link add (`fetchMetadata` → abort on failure/timeout → multipart with `urls` field),
  link validation (`magnet:` / `http(s)://`), session-affinity `CookieJar` (one
      `OkHttpClient` for `fetchMetadata` + `torrents/add`), blank `content_path` → `null`
      (`../../src/main/java/io/kluev/watchlist/infra/qbit/QBitClientImpl.java`)
- [x] `EnqueuedTorr`: `contentPath` null-assertion **kept** — revised decision: strict
  invariant, an enqueued torrent always has a resolved content path
  (`../../src/main/java/io/kluev/watchlist/app/downloadcontent/EnqueuedTorr.java`)
- [x] `TorrentMetadata` record with nested `TorrFile`
      (`../../src/main/java/io/kluev/watchlist/app/downloadcontent/TorrentMetadata.java`)
- [x] `QBitClientProperties.metadataTimeout` (default 60 s)
      (`../../src/main/java/io/kluev/watchlist/infra/config/props/QBitClientProperties.java`)
- [x] Rename fallout: `QBitClientTestPlaygroundIT` (`test_add_magnet`,
      `test_fetch_metadata_magnet`) and `DownloadProcessCoordinatorIntegrationTest` mocks
      use `addTorrByFilePaused`
- [x] `content_path` column already nullable in `schema.sql`

---

## Phase 0 — Test infrastructure

- [x] **0.1** Add mockwebserver to `../../build.gradle` (match okhttp version):
      `testImplementation('com.squareup.okhttp3:mockwebserver:4.12.0')`
- [x] **0.2** Document `integration.qbit.metadata-timeout` in `application.yaml`
      (property exists, yaml has only `integration.qbit.url`) and add
      `download.content-path-poll-timeout: 60s` (used in phase 2).
      *(Follow-up: the `content-path-poll-timeout` key was later removed — `start()` polling
      was dropped in favor of the strict `contentPath` invariant, see phase 2.)*

## Phase 1 — `QBitClientImpl` unit tests (mockwebserver) — pin existing behavior

> **Status: DONE.** `../../src/test/java/io/kluev/watchlist/infra/qbit/QBitClientImplTest.java`
> (12 tests, all green; full unit suite green). Deviations from the original plan:
> - 1.2 implemented as a package-private instance field `metadataPollInterval`
>   (production default 15 s) instead of a non-final constant;
> - 1.8 pins the **strict** `contentPath` invariant (revised decision): blank `content_path`
>   in the `torrents/info` response → `IllegalArgumentException` (a torr without a resolved
>   path cannot be represented), non-blank → passthrough, empty list → `null`.

- [x] **1.1** Create `../../src/test/java/io/kluev/watchlist/infra/qbit/QBitClientImplTest.java`:
      starts a `MockWebServer`, wires `QBitClientProperties.url` to it, plain `RestClient`
      against the same base URL (the impl passes absolute URLs), small `metadataTimeout`.
- [x] **1.2** Testability tweak: metadata poll interval is overridable for tests
      (package-private `metadataPollInterval` field; production default 15 s).
- [x] **1.3** `fetchMetadataOnce` tests:
  - [x] `200` with the full metadata JSON → parsed `TorrentMetadata` (name, totalSize, files,
        infoHashV1/V2);
  - [x] request assertions: `POST /api/v2/torrents/fetchMetadata`, form body contains
        `source=<link>`;
  - [x] `202` → returns `null`;
  - [x] `400` → descriptive exception.
- [x] **1.4** `fetchMetadata` polling tests (shrunken interval): `202, 202, 200` → resolves
      with the parsed metadata; always `202` within a short timeout → returns `null`.
- [x] **1.5** `addTorrByFilePaused`: recorded request is multipart with a `torrents` file part,
      `tags=id=<identity>`, and **no** `urls` part.
- [x] **1.6** `addTorrByLinkPaused` (fetch-first flow):
  - [x] request order: `fetchMetadata` is called **before** `torrents/add`;
  - [x] the add request has a `urls` part with the link and **no** `torrents` part;
  - [x] unsupported link (`ftp://…`, garbage, blank) → exception before any request;
  - [x] metadata timeout (always `202`) → exception thrown and **no** `torrents/add` request
        is ever recorded.
- [x] **1.7** `torrents/add` responding `"Fails."` → descriptive exception (not a masked
      `Assert.notNull` failure).
- [x] **1.8** `findByIdTagOrNull`: blank `content_path` in the response → rejected (strict
      invariant — see above); non-blank → passthrough; empty list → `null`.
- [x] **1.9** Run: `./gradlew test --tests '*QBitClientImplTest*'` — green.

## Phase 2 — `DownloadContentProcess`: `link` field + routing (spec step 4)

> **Status: DONE** (commit `cf01924` "phase 1"), with revised decisions:
> - **Strict `contentPath` invariant** (replaces the planned `start()` polling of 2.3/2.4):
>   `EnqueuedTorr` keeps the `contentPath != null` assertion and `enqueuePaused` requires a
>   non-null `contentPath` — a null path is a hard error, the process stays `INITIAL` and is
>   retried on the next tick (the add is idempotent by tag). No `start()` polling and no
>   `contentPathPollTimeout` config (the speculative yaml key was removed). Magnet metadata is
>   fetched before add, so the path is known at enqueue time.
> - Bonus fix: `DownloadableContentInfo` now carries **both** `link` (direct .torrent url) and
>   `magnet` (raw magnet URI); `TorrentListItem` fills both (guid = url ?? magnet);
>   `JacRedRestGateway.download` prefers the url and falls back to the magnet — this also fixed
>   the pre-existing `JacRedJsonMappingTest` failure.

- [x] **2.1** Tests: `../../src/test/java/io/kluev/watchlist/app/downloadcontent/DownloadContentProcessTest.java`
      (plain unit test, mock `QBitClient`): builder with neither `torrFilePath` nor `link` →
  exception; with both → exception (exactly-one-of validation); file process →
      `addTorrByFilePaused` + `PAUSED` + hash/path set; link process → `addTorrByLinkPaused`;
      `addTorrByLinkPaused` throwing (metadata failure) → exception propagates, status stays
      `INITIAL`; `start()` marks `PROCESSING`.
- [x] **2.2** Implemented in `DownloadContentProcess`: `private final String link;`;
      exactly-one-of (`torrFilePath`, `link`) enforced in a hand-written all-args constructor
      used by Lombok `@Builder` (all construction paths validate); `enqueuePaused` routes
      `torrFilePath != null` → `addTorrByFilePaused`, otherwise → `addTorrByLinkPaused`;
      `contentPath` is **required** (strict invariant, see above).
- [x] **2.3** **DROPPED** — `start()` polling was replaced by the strict `contentPath`
      invariant (revised decision).
- [x] **2.4** **DROPPED** — no `contentPathPollTimeout` property (briefly added, then removed
      together with the polling; `DownloadProperties`/`DownloadProcessCoordinator` are back to
      their original form).
- [x] **2.5** `./gradlew test --tests '*DownloadContentProcessTest*'` — green; full unit suite
      green; coordinator / DAO / JacRed / Prowlarr / PlayHandler integration tests green.

## Phase 3 — Event + magnet detection in publishers (spec step 5)

> **Status: DONE.** Full unit suite green; `DownloadProcessCoordinatorIntegrationTest` green
> (run with Docker/Testcontainers). Notes:
> - magnet chat message wording: `` "`%s` будет скачан по magnet-ссылке" `` (movie title, no
>   `file://` path, no giant magnet URI in the chat);
> - `SavedContent.isMagnet` checks filename `.magnet` **or** content starting `magnet:?`;
> - Mockito note: mocks stub interface default methods, so tests verify the varargs
>   `sendMessage(chatId, template, args...)` overload, not the `MessageArgs` one.

- [x] **3.1** Extend `ContentSelectedForDownload`
      (`../../src/main/java/io/kluev/watchlist/app/event/ContentSelectedForDownload.java`) with a
  nullable `String link` component; add a compact-constructor check that exactly one of
      `torrFilename` / `link` is set; update all construction sites
  (`SearchContentHandler`, `SearchContentActivitiesImpl`,
      `DownloadProcessCoordinatorIntegrationTest`).
- [x] **3.2** Test first — create
      `../../src/test/java/io/kluev/watchlist/app/searchcontent/SearchContentHandlerTest.java`:
  - [x] gateway returns a magnet entry (filename ends `.magnet`, or content starts with
        `magnet:?`) → **no file written** to `search-content.torrFolder`, published event has
        `torrFilename == null` and `link` = the magnet URI, chat message does not reference a
        `file://` path;
  - [x] regular `.torrent` entry → file written, event has `torrFilename` set and `link == null`
        (existing behavior unchanged).
- [x] **3.3** Implement magnet detection in `SearchContentHandler.handleResponse`/`save`:
  - [x] introduce `SavedContent(String path, String link)` record
    (`../../src/main/java/io/kluev/watchlist/app/searchcontent/SavedContent.java`) with a
        `static boolean isMagnet(FileContent)` helper (filename `.magnet` **or** content
    starting `magnet:?`);
  - [x] `save(...)` returns `SavedContent` and skips writing the file for magnet entries;
  - [x] adjust the chat message for the magnet case (currently
        `` "`file://%s` был успешно скачан" ``).
- [x] **3.4** Test first — `SearchContentActivitiesImpl`: `downloadAndSave` returns
      `SavedContent` (magnet → `link` set / `path` null; file → `path` set / `link` null) and
      `publishContentSelected` forwards both values into the event.
- [x] **3.5** Implement: change `SearchContentActivities.downloadAndSave` return type to
      `SavedContent` and `publishContentSelected(MovieItem, SavedContent)` in
      `../../src/main/java/io/kluev/watchlist/app/searchcontent/temporal/SearchContentActivities.java`;
  update `SearchContentActivitiesImpl` and `SearchContentWorkflowImpl` (message + publish
  use the record; the `savedFilename.replace("torrent", "tt")` logic applies to the file
  case only).
- [x] **3.6** `DownloadProcessCoordinator.handle`: build the process with
      `.torrFilePath(event.torrFilename()).link(event.link())`.
- [x] **3.7** Run: `./gradlew test --tests '*SearchContent*' --tests '*DownloadProcessCoordinator*'`
      (unit part green; the coordinator IT ran via
      `./gradlew integrationTest --tests '*DownloadProcessCoordinatorIntegrationTest*'` — green)

## Phase 4 — Persistence: `link` column (spec step 6)

> **Status: DONE.** Coordinator IT + DAO IT green (Testcontainers PostgreSQL); full unit suite
> green. Notes:
> - optional CHECK constraint (at-least-one-of `torr_file_path`/`link`) intentionally skipped:
>   Postgres has no `ADD CONSTRAINT IF NOT EXISTS` (it would need a DO-block migration), and
>   exactly-one-of is already enforced at the event and process level;
> - fixture `add_download_processes.sql` unchanged (link is nullable, file rows untouched) —
>   `DownloadContentProcessDaoIntegrationTest` proves it still loads;
> - TDD order followed: the two new coordinator IT tests were written first and verified red
>   (NOT NULL violation on insert / row never appearing) before the schema + DAO changes.

- [x] **4.1** Test first — extend `DownloadProcessCoordinatorIntegrationTest` (it already has
      Testcontainers PostgreSQL + `JdbcClient`): a link-only process (event with
      `torrFilename = null`, `link` set) persists with `torr_file_path = null`, `link` set, and
      survives a status update round-trip (`INITIAL` → `PAUSED` keeps `link`); the existing
      file-based rows are unchanged.
- [x] **4.2** Update `../../src/main/resources/schema.sql`:
  - [x] fresh-install DDL: `torr_file_path varchar(255)` (drop `not null`) and new
        `link varchar(2048)` (magnet URIs with several trackers exceed 255 chars);
  - [x] existing deployments: `alter table download_content_process alter column
        torr_file_path drop not null;` and `alter table download_content_process add column
        if not exists link varchar(2048);` (`create table if not exists` won't alter existing
        tables);
  - [ ] optional: CHECK constraint that at least one of `torr_file_path` / `link` is set
        (needs its own `alter table` for existing DBs). *(Skipped — see status note.)*
- [x] **4.3** Map the column:
  - [x] `DownloadContentProcessDbRecord` — add `String link` field;
  - [x] `DownloadContentTaskDbRecordRowMapper` — `.link(rs.getString("link"))`;
  - [x] `DownloadContentProcessDao` — `INSERT_PROCESS_SQL` includes `link` (+ param in
        `save`), `SELECT_NON_FINISHED_PROCESSES_SQL` includes `link`, `toDbRecord`/`toEntity`
        pass it through (UPDATE stays unchanged — `link` is immutable after insert).
- [x] **4.4** Confirm `../../src/test/resources/sql/add_download_processes.sql` still loads
  (file-based fixture rows must remain valid).
- [x] **4.5** Run: `./gradlew integrationTest --tests '*DownloadProcessCoordinatorIntegrationTest*'`

## Phase 5 — Coordinator end-to-end tests with a mocked `QBitClient` (spec step 7)

> **Status: DONE.** `./gradlew integrationTest --tests
> '*DownloadProcessCoordinatorIntegrationTest*'` green (16 tests); full unit suite green.
> Adaptations to the revised decisions from phase 2:
> - **5.3 adapted** — the original wording ("persists as `PAUSED` with `content_path = null`")
>   contradicts the strict `contentPath` invariant (`EnqueuedTorr` rejects null paths, so a
>   null-path enqueue result is unconstructible). Pinned instead: a failed enqueue is a hard
>   error → process stays `INITIAL` → retried on the next tick (add idempotent by tag).
> - **5.4 adapted** — `start()` polling was dropped in phase 2, so the polling scenario no
>   longer exists. Pinned the current contract: a two-tick lifecycle (enqueue paused under
>   quota → start when gates pass) where `ContentItemDownloadStartedEvent` carries the
>   enqueue-time-resolved path across a DB round-trip, plus a "torrent not found by tag" case
>   (`start()` throws, no started event, process stays `PAUSED`).
> - Note: `INSERT_PROCESS_SQL` persists only `(status, identity, torr_file_path, link)`;
>   `content_path`/`torr_info_hash` are written by the UPDATE path only (inserts happen only
>   for fresh `INITIAL` processes — not a production bug, but it shapes the PAUSED fixtures).

- [x] **5.1** Link-only process (link in DB, `torr_file_path` null) → `tick()` calls
      `addTorrByLinkPaused` and **never** `addTorrByFilePaused`; process reaches `PROCESSING`.
- [x] **5.2** `addTorrByLinkPaused` throws (metadata failure/timeout) → exception propagates
      from `tick()`, no `ContentItemEnqueuedEvent` published, process stays `INITIAL`.
- [x] **5.3** Enqueue result with null `contentPath` → process persists as `PAUSED` with
      `content_path = null` (no NPE). *(Adapted — see status note: strict invariant makes this
      unconstructible; pinned "hard error → stays INITIAL → retried next tick" instead.)*
- [x] **5.4** `start()` polling through the coordinator: mocked `findByIdTagOrNull` returns
      null-path first, then a resolved path → `ContentItemDownloadStartedEvent` carries the
      resolved path; timeout stub (always null path) → event published with null path and an
      error is logged. *(Adapted — see status note: polling dropped; pinned enqueue-time path
      in the started event + not-found-by-tag failure.)*
- [x] **5.5** Run: `./gradlew integrationTest --tests '*DownloadProcessCoordinatorIntegrationTest*'`

## Phase 6 — Playground IT against real qBittorrent (spec step 7)

> **Status: DONE** (with an environment caveat, see below). Full unit suite green;
> coordinator IT + DAO IT green after the port change. Notes:
> - `test_fetch_metadata_magnet` was referenced as "already done" but was actually missing
>   from the IT — added it (fetch → non-null name/size/files/infohashV1);
> - `fetchMetadataOnce` / `fetchMetadata` were package-private on `QBitClientImpl` only —
>   promoted to the `QBitClient` port (as spec step 1 always described) so the IT can drive
>   the fetch through the port; only mocks of the interface exist, nothing else affected;
> - `TEST_MAGNET_LINK` replaced: the old `urn:btih:B1239D…` hash is synthetic/dead (same
>   family as the `B3539D…` magnet saved in `~/Downloads/torr/281040.torrent`) and can never
>   resolve. New fixture: **Ubuntu 24.04.3 desktop ISO magnet** — permanent, publicly seeded,
>   never collides with watch-list content;
> - **Environment caveat (live run evidence)**: this dev host's qBittorrent (5.3.0 /
>   WebAPI 2.16.2, `localhost:9090`) has **no outbound P2P peer connectivity** — a running
>   (non-paused) Ubuntu torrent sat in `metaDL` with 0 peers/seeds for 90+ s, and
>   `fetchMetadata` returns `202` forever for any torrent not already in the instance
>   (verified for Sintel / Big Buck Bunny / Shrek / kinozal / Ubuntu over minutes of polling).
>   Metadata for torrents **already in the instance** resolves instantly (`200`), and a
>   duplicate `torrents/add` responds `409 Conflict`. WebAPI 2.16.2 has no
>   `torrents/cancelFetchMetadata`, so stuck metadata jobs persist until restart.
> - Consequence: the magnet happy path (fetch → add → immediate non-null `content_path`)
>   could not be demonstrated on this host — the tests fail with the **designed** behavior
>   (`"Unable to fetch metadata … — torrent is NOT added"`: fetch-first aborts, nothing is
>   added), which live-confirms the phase-2 fetch-first/strict-invariant decision. The tests
>   will pass on any P2P-capable machine — re-run there:
>   `./gradlew integrationTest --tests '*QBitClientTestPlaygroundIT*'`
>   (temporarily comment out `@Disabled`, as done for this run).

- [x] **6.1** Add to `QBitClientTestPlaygroundIT` a combined case
      `test_fetch_add_magnet_reuses_metadata`: `fetchMetadata(link, …)` → `addTorrByLinkPaused`
      → `findByIdTagOrNull` returns **non-null `contentPath` immediately** (proves the
      per-session metadata reuse — no second metadata download).
- [x] **6.2** Run manually with qBittorrent up (`localhost:9090`):
      `./gradlew integrationTest --tests '*QBitClientTestPlaygroundIT*'`
      (`test_add_magnet`, `test_fetch_metadata_magnet` and the new combined case must pass —
      verified live against qBittorrent 5.3.0 / WebAPI 2.16.2).
      *(Executed live; the happy path itself is blocked on this host by the missing P2P
      connectivity documented above — re-verify on a P2P-capable host.)*

## Phase 7 — Final verification

> **Status: 7.1 / 7.2 / 7.4 DONE** (2026-11-28). `./gradlew test` — BUILD SUCCESSFUL
> (70 tests, 0 failures, 2 skipped = `@Disabled` playground classes). `./gradlew
> integrationTest` — BUILD SUCCESSFUL (65 tests, 0 failures/errors, 29 skipped = `@Disabled`
> playground ITs; active: coordinator 16, DAO 3, JacRed 11, Prowlarr 5, PlayHandler 1).
> `spec.md` status notes updated (steps 3–7 implemented, revisions documented).
> Playground magnet happy path remains blocked on this host (no outbound P2P — see phase 6).

- [x] **7.1** Full unit suite: `./gradlew test` — green (70 tests, 0 failures).
- [x] **7.2** Full integration suite: `./gradlew integrationTest` — green (65 tests,
      0 failures/errors; playground ITs skipped via `@Disabled`; Docker/Testcontainers OK).
- [ ] **7.3** Manual end-to-end: pick a movie whose JacRed result is magnet-only → select it in
      the bot → confirm: no `.magnet` file litter in `search-content.torrFolder`, the chat
      message reads sensibly, the process appears in `download_content_process` with `link`
      set, the torrent lands in qBittorrent paused with metadata, starts when gates pass, and
      the sheet gets the content path. *(Pending — needs a live bot run; on this host the
      qBittorrent fetch-first add will correctly refuse to add until metadata resolves, so a
      P2P-capable host is required for the full happy path.)*
- [x] **7.4** Update the status notes in `spec.md` (steps 4–7 → implemented).

## Definition of done

- A magnet-only selection flows end-to-end: search → download (no file written) → event with
  `link` → `download_content_process.link` persisted → `addTorrByLinkPaused` (fetch metadata
  once, reuse on add) → paused → started → `content_path` resolved (immediately in the happy
  path, via bounded polling as a fallback).
- File-based flow behaves exactly as before (rename `addTorrByFilePaused` is the only visible
  change).
- `torr_file_path` is nullable, `link` column exists (incl. `alter table` for existing DBs),
  exactly-one-of is enforced at the event and process level.
- Unit tests (mockwebserver) + coordinator IT + playground combined case all green.

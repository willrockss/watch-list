-- V1: legacy application schema (moved from schema.sql; kept idempotent so the
-- migration also applies cleanly when baseline-on-migrate skips execution on
-- databases that already contain these tables).
create table if not exists telegram_session (
    id bigint primary key generated always as identity,
    username varchar(255) unique not null,
    chat_id bigint not null,
    last_message_received_at timestamptz default current_timestamp not null
);

create table if not exists chat_session (
    id bigint primary key generated always as identity,
    source text not null,
    raw_user_id text not null,
    chat_id text not null,
    context jsonb,
    last_message_received_at timestamptz default current_timestamp not null,

    constraint uq_chat_session_source_raw_user_id unique (source, raw_user_id)
);

create table if not exists download_content_process (
    id bigint primary key generated always as identity,
    status varchar(30) not null,
    run_iteration integer not null default 0,
    content_item_identity varchar(255) unique not null,
    torr_file_path varchar(255), -- nullable: magnet-based processes have no local .torrent file
    link text,                   -- magnet: or http(s) link; mutually exclusive with torr_file_path
    torr_info_hash varchar(40),
    content_path varchar(255), -- might be null at INITIAL status
    created_at timestamptz default current_timestamp not null,
    updated_at timestamptz default current_timestamp not null,
    next_run_after timestamptz default current_timestamp not null,
    context jsonb
);

-- Migrations for existing deployments: `create table if not exists` does not alter existing tables.
alter table download_content_process alter column torr_file_path drop not null;
alter table download_content_process add column if not exists link varchar(2048);

-- Spring Modulith event publication registry (durable events).
-- Schema mirrors the PostgreSQL "current" schema expected by spring-modulith-events-jdbc 2.2.x.
create table if not exists event_publication (
    id uuid not null,
    listener_id text not null,
    event_type text not null,
    serialized_event text not null,
    publication_date timestamp with time zone not null,
    completion_date timestamp with time zone,
    status text,
    completion_attempts int,
    last_resubmission_date timestamp with time zone,
    primary key (id)
);
create index if not exists event_publication_serialized_event_hash_idx on event_publication using hash(serialized_event);
create index if not exists event_publication_by_completion_date_idx on event_publication (completion_date);

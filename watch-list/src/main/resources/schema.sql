--Deprecated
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

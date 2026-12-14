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
-- nflow engine tables (public schema; nflow hardcodes the nflow_* names).
-- The bundled nflow DDL is not idempotent (CREATE TYPE AS ENUM has no IF NOT EXISTS and
-- Spring's schema.sql splitter cannot handle dollar-quoted DO blocks), so enums are created
-- through a plpgsql helper whose single-quoted body is safe for Spring init.
create or replace function nflow_ensure_enums() returns void as '
begin
  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = ''workflow_status'' and n.nspname = ''public'') then
    create type workflow_status as enum (''created'', ''executing'', ''inProgress'', ''finished'', ''manual'');
  end if;
  if not exists (select 1 from pg_type t join pg_namespace n on n.oid = t.typnamespace
                 where t.typname = ''action_type'' and n.nspname = ''public'') then
    create type action_type as enum (''stateExecution'', ''stateExecutionFailed'', ''recovery'', ''externalChange'');
  end if;
end;
' language plpgsql;
select nflow_ensure_enums();

-- Production tables (nflow engine, public schema)

create table if not exists nflow_workflow (
  id bigserial primary key,
  status workflow_status not null,
  parent_workflow_id bigint default null,
  parent_action_id bigint default null,
  retries int not null default 0,
  priority smallint not null default 0,
  created timestamptz not null default current_timestamp,
  modified timestamptz not null default current_timestamp,
  next_activation timestamptz,
  external_next_activation timestamptz,
  started timestamptz,
  executor_id int,
  workflow_signal int,
  type varchar(64) not null,
  external_id varchar(64) not null,
  state varchar(64) not null,
  executor_group varchar(64) not null,
  business_key varchar(64),
  state_text varchar(128),
  constraint nflow_workflow_uniq unique (external_id, type, executor_group)
) WITH (fillfactor=95);

create or replace function update_modified() returns trigger language plpgsql as '
begin
  if NEW.modified = OLD.modified then
    NEW.modified := now();
  end if;
  return NEW;
end;
';

drop trigger if exists update_nflow_modified on nflow_workflow;
create trigger update_nflow_modified before update on nflow_workflow for each row execute procedure update_modified();

drop index if exists nflow_workflow_polling;
create index nflow_workflow_polling on nflow_workflow(next_activation, status, executor_id, executor_group) where next_activation is not null;

drop index if exists idx_workflow_parent;
create index idx_workflow_parent on nflow_workflow(parent_workflow_id) where parent_workflow_id is not null;

create table if not exists nflow_workflow_action (
  id bigserial not null,
  workflow_id bigint not null,
  executor_id int not null default -1,
  type action_type not null,
  execution_start timestamptz not null,
  execution_end timestamptz not null,
  retry_no int not null,
  state varchar(64) not null,
  state_text varchar(128),
  constraint nflow_workflow_action_pkey primary key (id) WITH (fillfactor=100),
  constraint fk_action_workflow_id foreign key (workflow_id) references nflow_workflow(id)
);

drop index if exists nflow_workflow_action_workflow;
create index nflow_workflow_action_workflow on nflow_workflow_action(workflow_id) WITH (fillfactor=100);

create table if not exists nflow_workflow_state (
  workflow_id bigint not null,
  action_id bigint not null,
  state_key varchar(64) not null,
  state_value text not null,
  constraint pk_workflow_state primary key (workflow_id, action_id, state_key) WITH (fillfactor=100),
  constraint fk_state_workflow_id foreign key (workflow_id) references nflow_workflow(id)
);

create table if not exists nflow_executor (
  id serial primary key,
  host varchar(253) not null,
  pid int not null,
  executor_group varchar(64),
  started timestamptz not null default current_timestamp,
  active timestamptz not null,
  expires timestamptz not null,
  stopped timestamptz,
  recovered timestamptz
);

create table if not exists nflow_workflow_definition (
  type varchar(64) not null,
  definition_sha1 varchar(40) not null,
  definition text not null,
  created timestamptz not null default current_timestamp,
  modified timestamptz not null default current_timestamp,
  modified_by int not null,
  executor_group varchar(64) not null,
  constraint pk_workflow_definition primary key (type, executor_group)
);

drop trigger if exists update_nflow_definition_modified on nflow_workflow_definition;
create trigger update_nflow_definition_modified before update on nflow_workflow_definition for each row execute procedure update_modified();

-- Archive tables
-- - no default values
-- - no triggers
-- - no auto increments
-- - 100% fillfactor on everything

create table if not exists nflow_archive_workflow (
  id bigint not null,
  status workflow_status not null,
  parent_workflow_id bigint,
  parent_action_id bigint,
  retries int not null,
  priority smallint not null,
  created timestamptz not null,
  modified timestamptz not null,
  next_activation timestamptz,
  external_next_activation timestamptz,
  started timestamptz,
  executor_id int,
  workflow_signal int,
  type varchar(64) not null,
  external_id varchar(64) not null,
  state varchar(64) not null,
  executor_group varchar(64) not null,
  business_key varchar(64),
  state_text varchar(128),
  constraint nflow_archive_workflow_pkey primary key (id) WITH (fillfactor=100)
);

drop index if exists idx_workflow_archive_parent;
create index idx_workflow_archive_parent on nflow_archive_workflow(parent_workflow_id) with (fillfactor=100) where parent_workflow_id is not null;

drop index if exists idx_workflow_archive_type;
create index idx_workflow_archive_type on nflow_archive_workflow(type) with (fillfactor=100);

create table if not exists nflow_archive_workflow_action (
  id bigint not null,
  workflow_id bigint not null,
  executor_id int not null,
  type action_type not null,
  execution_start timestamptz not null,
  execution_end timestamptz not null,
  retry_no int not null,
  state varchar(64) not null,
  state_text varchar(128),
  constraint nflow_archive_workflow_action_pkey primary key (id) WITH (fillfactor=100),
  constraint fk_arch_action_wf_id foreign key (workflow_id) references nflow_archive_workflow(id)
);

drop index if exists nflow_archive_workflow_action_workflow;
create index nflow_archive_workflow_action_workflow on nflow_archive_workflow_action(workflow_id) with (fillfactor=100);

create table if not exists nflow_archive_workflow_state (
  workflow_id bigint not null,
  action_id bigint not null,
  state_key varchar(64) not null,
  state_value text not null,
  constraint pk_arch_workflow_state primary key (workflow_id, action_id, state_key) with (fillfactor=100),
  constraint fk_arch_state_wf_id foreign key (workflow_id) references nflow_archive_workflow(id)
);

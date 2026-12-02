create sequence study_session_number;

create table study_settings (
    id integer primary key check (id = 1),
    explanation_enabled boolean not null,
    real_mode boolean not null
);
insert into study_settings values (1, true, false);

create table study_configuration_versions (
    fingerprint varchar(64) primary key,
    snapshot jsonb not null,
    created_at timestamptz not null default now()
);

create table study_sessions (
    id uuid primary key,
    session_number bigint not null unique default nextval('study_session_number'),
    start_hash varchar(64) not null unique,
    credential_hash varchar(64) not null unique,
    identifier varchar(250) not null,
    first_name varchar(100),
    last_name varchar(100),
    status varchar(20) not null check (status in ('UNINITIALIZED','IN_PROGRESS','COMPLETED','ABANDONED','EXPIRED')),
    explanation_enabled boolean not null,
    real_mode boolean not null,
    configuration_id varchar(64) not null references study_configuration_versions(fingerprint),
    step_index integer not null check (step_index >= 1),
    revision integer not null check (revision >= 0),
    draft_sequence integer not null default 0,
    draft jsonb not null default '{}',
    created_at timestamptz not null,
    last_activity timestamptz not null,
    expires_at timestamptz not null,
    completed_at timestamptz
);
create index sessions_status_expiry on study_sessions(status, expires_at);

create table session_answers (
    session_id uuid not null references study_sessions(id) on delete cascade,
    step_id varchar(80) not null,
    question_id varchar(80) not null,
    answer jsonb not null,
    submitted_at timestamptz not null,
    primary key (session_id, step_id, question_id)
);
create table answer_revisions (
    id bigint generated always as identity primary key,
    session_id uuid not null references study_sessions(id) on delete cascade,
    step_id varchar(80) not null,
    revision integer not null,
    stage varchar(12) not null check (stage in ('DRAFT','COMMITTED')),
    answers jsonb not null,
    saved_at timestamptz not null
);
create index answer_revisions_session on answer_revisions(session_id, id);

create table session_events (
    event_id uuid primary key,
    sequence bigint generated always as identity unique,
    session_id uuid not null references study_sessions(id) on delete cascade,
    step_id varchar(80) not null,
    event_type varchar(40) not null,
    client_at timestamptz,
    received_at timestamptz not null,
    revision integer not null,
    payload jsonb not null default '{}'
);
create index session_events_session on session_events(session_id, sequence desc);
create table configuration_change_events (
    id bigint generated always as identity primary key,
    event_type varchar(40) not null,
    changed_at timestamptz not null default now(),
    payload jsonb not null
);

create table study_invitations (
    code_hash varchar(64) primary key,
    participant_id varchar(64) not null,
    expires_at timestamptz not null,
    claimed boolean not null default false
);
create index study_invitations_participant_expiry on study_invitations(participant_id, expires_at);

alter table study_sessions
    add column token_required boolean not null default false,
    add column pending_participant_id varchar(64);

create unique index study_sessions_participant_id on study_sessions(identifier)
    where token_required and identifier not like 'uninitialized#%';

update study_sessions set status = 'EXPIRED' where status = 'UNINITIALIZED';

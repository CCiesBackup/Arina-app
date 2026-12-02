alter table study_sessions
    add column can_review_previous boolean not null default false,
    add column return_draft jsonb;

update study_sessions set can_review_previous = true
where step_index > 1 and status in ('UNINITIALIZED', 'IN_PROGRESS', 'COMPLETED');

create index session_events_step_revision on session_events(session_id, revision, step_id)
    where event_type = 'STEP_ENTERED';

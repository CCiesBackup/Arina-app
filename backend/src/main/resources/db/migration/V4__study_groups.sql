alter table study_invitations
    add column group_id integer not null default 1 check (group_id in (1, 2));
alter table study_invitations alter column group_id drop default;

alter table study_sessions
    add column group_id integer check (group_id in (1, 2));

-- A run can pause for a person (block 4.2.2): the policy sent one of its tool calls for approval.
-- It is not finished, so it has no end time; it has no job either until someone decides.

alter table runs drop constraint runs_status_check;
alter table runs add constraint runs_status_check
    check (status in ('queued', 'running', 'awaiting_approval', 'answered', 'stopped', 'failed', 'cancelled'));

alter table runs drop constraint runs_check;
alter table runs add constraint runs_finished_at_check
    check ((finished_at is null) = (status in ('queued', 'running', 'awaiting_approval')));

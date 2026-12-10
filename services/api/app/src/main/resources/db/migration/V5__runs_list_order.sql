-- The runs list (GET /runs) pages newest first by (created_at, id): the id breaks ties between
-- runs created in the same microsecond, so a page boundary never repeats or skips a run.
-- This index serves that order directly; it replaces the one on created_at alone.

create index runs_by_created_at_and_id on runs (created_at desc, id desc);
drop index runs_by_created_at;

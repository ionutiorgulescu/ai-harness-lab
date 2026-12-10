-- The run queue (ADR 0013): a row for each run that has a next piece of work to do. Written in
-- the same transaction as the run's state, so a run is never saved without its next piece
-- queued, or the other way round. Times come from the database's clock, the same for every
-- process.

create table run_jobs (
    run_id       uuid        primary key references runs,
    run_at       timestamptz not null, -- due from then: now, or later after a failed attempt
    attempts     integer     not null default 0 check (attempts >= 0), -- tries of this piece so far
    locked_by    text,                 -- the worker holding the lease
    locked_until timestamptz,          -- the lease: after this, another worker may take the job
    check ((locked_by is null) = (locked_until is null))
);

-- What a worker looks for: due jobs, oldest first.
create index run_jobs_due on run_jobs (run_at);

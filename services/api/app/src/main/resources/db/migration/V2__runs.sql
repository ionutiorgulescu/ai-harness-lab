-- The research agent's runs, saved after every piece of work so a run can stop and carry on
-- (block 4.1). `state` is core's RunState as JSON (RunStateCodec): everything the run has done,
-- enough to resume it. `run_events` is its history, in order, and can only grow.

create table runs (
    id          uuid primary key,
    question    text        not null,
    prompt_id   text        not null, -- the prompt and its version, e.g. research-agent@v3
    status      text        not null
        check (status in ('queued', 'running', 'answered', 'stopped', 'failed', 'cancelled')),
    state       jsonb       not null,
    version     integer     not null, -- optimistic locking: every save checks it and adds 1
    created_at  timestamptz not null,
    updated_at  timestamptz not null,
    finished_at timestamptz,
    -- A run has an end time exactly when it has ended.
    check ((finished_at is null) = (status in ('queued', 'running')))
);

create index runs_by_created_at on runs (created_at desc);

create table run_events (
    run_id     uuid        not null references runs,
    seq        integer     not null check (seq > 0), -- 1, 2, 3... per run, in the order they happened
    type       text        not null,                 -- e.g. model.replied, tool.finished
    data       jsonb       not null,                 -- figures only: what was said is in runs.state
    created_at timestamptz not null,
    primary key (run_id, seq)
);

-- Append-only, enforced here rather than trusted to the code: history can't be rewritten, even
-- by a bug. (A run is therefore never deleted either: its events reference it.)
create function refuse_run_event_changes() returns trigger
    language plpgsql as
$$
begin
    raise exception 'run_events is append-only: % is not allowed', tg_op;
end
$$;

create trigger run_events_append_only
    before update or delete or truncate on run_events
    for each statement execute function refuse_run_event_changes();

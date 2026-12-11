-- A person can take a finished run off the runs list. The run is hidden, not deleted: its events
-- are the record of what the agent did and who approved it, and paper orders point at its calls.
-- The list skips hidden runs; the run itself can still be read by its id.

alter table runs add column hidden_at timestamptz;

-- Serves the list's order over the runs still shown.
create index runs_shown_by_created_at_and_id on runs (created_at desc, id desc) where hidden_at is null;
drop index runs_by_created_at_and_id;

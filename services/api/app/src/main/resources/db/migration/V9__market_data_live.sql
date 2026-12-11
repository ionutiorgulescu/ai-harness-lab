-- Market data is fetched when it is asked about (ADR 0020), so a ticker can join after the
-- snapshot. Which run first asked for it: the policy caps how many new tickers one run may add.
-- Null for a ticker from the snapshot or a refresh.
alter table securities add column added_by_run uuid;
create index securities_added_by_run on securities (added_by_run) where added_by_run is not null;

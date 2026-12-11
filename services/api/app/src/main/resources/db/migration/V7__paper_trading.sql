-- Paper trading (block 4.2): simulated money only, never a real brokerage. Positions and cash are
-- not stored: they are worked out from the orders, so there is no second copy to drift.
--
-- No foreign keys to securities: a market-data re-import deletes a ticker and cascades, which
-- would erase the account's history. The tools check that a ticker exists before they use it.

-- The one account. Its row is also the lock every order takes (select ... for update), so two
-- runs can't both spend the same cash or sell the same shares. The starting cash is history, not
-- a setting: changing it later would change every past profit and loss.
create table paper_account (
    id            smallint primary key default 1 check (id = 1),
    starting_cash numeric  not null check (starting_cash >= 0),
    opened_at     timestamptz not null default now()
);
insert into paper_account (starting_cash) values (100000);

-- Every filled order. The key is the tool call's idempotency key (the run's id and the model's
-- call id): a call run again after a crash finds its order and places nothing new.
create table paper_orders (
    id              bigint generated always as identity primary key,
    idempotency_key text    not null unique,
    symbol          text    not null,
    side            text    not null check (side in ('buy', 'sell')),
    quantity        integer not null check (quantity > 0),
    price           numeric not null check (price > 0),
    placed_at       timestamptz not null default clock_timestamp()
);
create index paper_orders_symbol on paper_orders (symbol, id);

-- Tickers to keep an eye on, and why. Adding one again updates the reason.
create table watchlist (
    symbol   text primary key,
    reason   text not null check (length(reason) between 1 and 300),
    added_by text not null, -- the idempotency key of the call that last set it
    added_at timestamptz not null default clock_timestamp()
);

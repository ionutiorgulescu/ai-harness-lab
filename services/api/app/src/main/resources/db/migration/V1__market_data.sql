-- Market data imported from the snapshot files (ADR 0004), one set of rows per ticker.
-- The agent's tools only read these tables. Re-importing a ticker deletes its security row,
-- which removes everything else for it (on delete cascade), then inserts the new rows.
-- Amounts are numeric: exact decimals, so sums and returns don't pick up float rounding.

create table securities (
    symbol         text primary key,
    name           text        not null,
    quote_type     text        not null, -- EQUITY, ETF, INDEX...
    exchange       text,
    currency       text,
    sector         text,
    industry       text,
    country        text,
    employees      bigint,
    website        text,
    summary        text,
    price          numeric, -- the last quote, at market_time
    previous_close numeric,
    market_time    timestamptz,
    key_stats      jsonb       not null, -- read whole, never queried field by field
    fetched_at     timestamptz not null,
    source         text        not null  -- the library that fetched it, e.g. yahoo-finance2@4.0.6
);

create table daily_prices (
    symbol    text    not null references securities on delete cascade,
    date      date    not null,
    open      numeric not null,
    high      numeric not null,
    low       numeric not null,
    close     numeric not null,
    adj_close numeric not null, -- adjusted for splits and dividends: use it for returns
    volume    bigint  not null,
    primary key (symbol, date)
);

create table dividends (
    symbol text    not null references securities on delete cascade,
    date   date    not null,
    amount numeric not null,
    primary key (symbol, date)
);

create table splits (
    symbol      text    not null references securities on delete cascade,
    date        date    not null,
    numerator   numeric not null,
    denominator numeric not null,
    primary key (symbol, date)
);

create table financial_statements (
    symbol                   text not null references securities on delete cascade,
    period_type              text not null check (period_type in ('annual', 'quarterly')),
    period_end               date not null,
    total_revenue            numeric,
    cost_of_revenue          numeric,
    gross_profit             numeric,
    research_and_development numeric,
    operating_income         numeric,
    ebitda                   numeric,
    net_income               numeric,
    diluted_eps              numeric,
    diluted_average_shares   numeric,
    total_assets             numeric,
    total_liabilities        numeric,
    stockholders_equity      numeric,
    total_debt               numeric,
    cash_and_equivalents     numeric,
    operating_cash_flow      numeric,
    capital_expenditure      numeric,
    free_cash_flow           numeric,
    dividends_paid           numeric,
    share_repurchases        numeric,
    primary key (symbol, period_type, period_end)
);

-- One article can be about several tickers; each ticker's snapshot lists it.
create table news (
    symbol          text        not null references securities on delete cascade,
    id              text        not null,
    title           text        not null,
    publisher       text        not null,
    published_at    timestamptz not null,
    link            text        not null,
    related_tickers text[]      not null,
    primary key (symbol, id)
);

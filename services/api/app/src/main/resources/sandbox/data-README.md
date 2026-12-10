# Market data

Read-only CSV files with a header row. Dates are `YYYY-MM-DD`; amounts are in the security's
currency (see `securities.csv`), exact as stored. An empty field means the value is unknown.

| File                | One row per                     | Columns                                                                                                                  |
| ------------------- | ------------------------------- | ------------------------------------------------------------------------------------------------------------------------ |
| `prices/SYMBOL.csv` | trading day of one security     | `date, open, high, low, close, adj_close, volume`                                                                        |
| `securities.csv`    | security                        | `symbol, name, quote_type, exchange, currency, sector, industry, country, employees, price, previous_close, market_time` |
| `dividends.csv`     | dividend paid                   | `symbol, date, amount` (per share)                                                                                       |
| `splits.csv`        | stock split                     | `symbol, date, numerator, denominator` (2-for-1 is 2, 1)                                                                 |
| `financials.csv`    | reported period of one security | `symbol, period_type` (`annual` or `quarterly`), `period_end`, then one column per statement line                        |

- `close` is the price as traded; `adj_close` is adjusted for splits and dividends. Use
  `adj_close` for returns, so dividends are included, and `close` for price levels.
- A period's return is measured from the last close before it starts.
- Load what you need: `pd.read_csv("/data/prices/AAPL.csv", parse_dates=["date"], index_col="date")`.

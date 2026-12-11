# 0018. The paper account: orders on record, positions worked out

- **Status:** Accepted
- **Date:** 2026-12-11

## Context

Block 4.2 lets the agent change things: keep a watchlist and place orders in a paper account
(simulated money, never a real brokerage). Orders must survive crashes without being placed
twice, two runs at once must not overspend, and the account must stay right if the market data
is imported again.

## Decision

- **Three tools.** `get_portfolio` reads (`NONE`); `add_to_watchlist` writes (`WRITE`, counted by
  the write budget); `place_paper_order` moves money (`MONEY`): the policy pauses every order
  for a person (ADR 0017), and rule `order-size` refuses one over
  `harness.policy.max-shares-per-order` before anyone is asked.
- **Simple fills.** An order fills at once at the snapshot's latest price, whole shares only, no
  fees or slippage. Long only: no sale bigger than what is held, no buy bigger than the cash.
  Those checks run when the order is placed, after approval, and a broken one goes back to the
  model as a tool failure.
- **Orders are the record; cash and positions are worked out from them.** `paper_orders` keeps
  every fill; cash is the starting cash less buys plus sales, and a position's average cost
  comes from replaying its orders (a sale doesn't change it). No second copy to drift.
- **The starting cash is data, set by the migration** (100,000), not a setting: changing it later
  would change every past profit and loss.
- **Once per call.** An order is keyed by the call's idempotency key (`unique`); a call run again
  after a crash finds its order and places nothing new.
- **One order at a time.** Each order locks the account's single row (`select ... for update`)
  before it reads the cash and the shares held, so two runs at once can't both spend the same
  cash.
- **No foreign keys to `securities`.** Importing a ticker again deletes it with `cascade`, which
  would erase its orders. The account checks that a ticker exists instead.
- **`GET /portfolio`** shows the account, rounded to cents, for the console.

## Consequences

- An order can't run without a person's approval, can't run twice, and can't overspend, whatever
  the model does.
- Working out positions reads every order; fine for a paper account, and the place to add a
  stored snapshot if it ever grows.
- Prices are the snapshot's, so the portfolio's value only moves when the data is imported
  again.

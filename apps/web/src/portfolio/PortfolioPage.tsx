import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router';
import { getPortfolio, listOrders } from '../api/client';
import type { Order, Portfolio, Position, WatchlistEntry } from '../api/types';
import { ago } from '../shared/format';
import { Header } from '../shared/Header';
import layout from '../shared/page.module.css';
import ui from '../shared/ui.module.css';
import { useNow } from '../shared/useNow';
import { signedPct, signedUsd, trend, usd } from './money';
import styles from './PortfolioPage.module.css';

/** Re-read on every visit and on coming back to the tab: an approved order may have filled since. */
const FRESH = { staleTime: 0, refetchOnMount: 'always', refetchOnWindowFocus: true } as const;

/**
 * `/portfolio`: the paper account. What it is worth, what it holds, the orders that made it, and
 * the watchlist. Each order and watchlist entry links to the run it came from, where the approval
 * that let it through is on record. Read-only: only the agent changes the account, and every order
 * waits for a person.
 */
export function PortfolioPage() {
  const portfolio = useQuery({ queryKey: ['portfolio'], queryFn: getPortfolio, ...FRESH });
  const orders = useQuery({ queryKey: ['portfolio', 'orders'], queryFn: listOrders, ...FRESH });
  const now = useNow(true, 30_000);

  return (
    <main className={layout.page}>
      <Header question="Paper portfolio" />
      {portfolio.isError && (
        <p className={`${ui.panel} ${layout.message}`} role="alert">
          Couldn&apos;t load the account: {portfolio.error.message}
        </p>
      )}
      {portfolio.data && (
        <div className={styles.columns}>
          <Summary account={portfolio.data} />
          <Positions account={portfolio.data} />
          <Orders orders={orders.data} failed={orders.isError} now={now} />
          <Watchlist entries={portfolio.data.watchlist} now={now} />
        </div>
      )}
    </main>
  );
}

function Summary({ account }: { account: Portfolio }) {
  const tiles = [
    { label: 'Total value', value: usd(account.totalValue) },
    { label: 'Cash', value: usd(account.cash) },
    { label: 'Invested', value: usd(account.positionsValue) },
  ];
  return (
    <section className={`${ui.panel} ${styles.summary}`} aria-label="Summary">
      {tiles.map((tile) => (
        <div key={tile.label} className={styles.tile}>
          <span className={ui.label}>{tile.label}</span>
          <span className={styles.figure}>{tile.value}</span>
        </div>
      ))}
      <div className={styles.tile} data-trend={trend(account.profitLoss)}>
        <span className={ui.label}>Profit / loss</span>
        <span className={styles.figure}>{signedUsd(account.profitLoss)}</span>
        <span className={styles.sub}>
          {signedPct(account.profitLoss, account.startingCash)} since {usd(account.startingCash)}
        </span>
      </div>
      <p className={styles.footnote}>
        Paper money only. Prices are the market-data snapshot&apos;s latest closes, not live quotes.
      </p>
    </section>
  );
}

function Positions({ account }: { account: Portfolio }) {
  return (
    <section className={`${ui.panel} ${styles.card}`} aria-label="Positions">
      <h2 className={ui.label}>Positions</h2>
      {account.positions.length === 0 ? (
        <p className={styles.empty}>
          No shares held yet. Ask the agent to buy some; you approve each order.
        </p>
      ) : (
        <table className={styles.table}>
          <thead>
            <tr>
              <th scope="col">Symbol</th>
              <th scope="col">Shares</th>
              <th scope="col">Avg cost</th>
              <th scope="col">Price</th>
              <th scope="col">Value</th>
              <th scope="col">P/L</th>
              <th scope="col">Weight</th>
            </tr>
          </thead>
          <tbody>
            {account.positions.map((position) => (
              <PositionRow key={position.symbol} position={position} total={account.totalValue} />
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function PositionRow({ position, total }: { position: Position; total: number }) {
  const cost = position.averageCost * position.shares;
  return (
    <tr>
      <th scope="row">{position.symbol}</th>
      <td>{position.shares}</td>
      <td>{usd(position.averageCost)}</td>
      <td>{position.price === undefined ? 'no price' : usd(position.price)}</td>
      <td>{position.value === undefined ? '–' : usd(position.value)}</td>
      <td data-trend={trend(position.profitLoss)}>
        {position.profitLoss === undefined
          ? '–'
          : `${signedUsd(position.profitLoss)} (${signedPct(position.profitLoss, cost)})`}
      </td>
      <td>{total === 0 ? '–' : `${(((position.value ?? cost) / total) * 100).toFixed(1)}%`}</td>
    </tr>
  );
}

function Orders({
  orders,
  failed,
  now,
}: {
  orders: Order[] | undefined;
  failed: boolean;
  now: number;
}) {
  return (
    <section className={`${ui.panel} ${styles.card}`} aria-label="Orders">
      <h2 className={ui.label}>Orders</h2>
      {failed && <p className={styles.empty}>Couldn&apos;t load the orders.</p>}
      {orders?.length === 0 && <p className={styles.empty}>No orders yet.</p>}
      {orders && orders.length > 0 && (
        <table className={styles.table}>
          <thead>
            <tr>
              <th scope="col">When</th>
              <th scope="col">Order</th>
              <th scope="col">Price</th>
              <th scope="col">Total</th>
              <th scope="col">Run</th>
            </tr>
          </thead>
          <tbody>
            {orders.map((order) => (
              <tr key={order.id}>
                <td title={order.placedAt}>{ago(order.placedAt, now)}</td>
                <th scope="row" data-side={order.side}>
                  {order.side === 'buy' ? 'Buy' : 'Sell'} {order.quantity} {order.symbol}
                </th>
                <td>{usd(order.price)}</td>
                <td>{usd(order.total)}</td>
                <td>{order.runId ? <Link to={`/runs/${order.runId}`}>open run</Link> : '–'}</td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </section>
  );
}

function Watchlist({ entries, now }: { entries: WatchlistEntry[]; now: number }) {
  return (
    <section className={`${ui.panel} ${styles.card}`} aria-label="Watchlist">
      <h2 className={ui.label}>Watchlist</h2>
      {entries.length === 0 ? (
        <p className={styles.empty}>Nothing on the watchlist.</p>
      ) : (
        <ul className={styles.watchlist}>
          {entries.map((entry) => (
            <li key={entry.symbol}>
              <span className={styles.symbol}>{entry.symbol}</span>
              <span className={styles.reason}>{entry.reason}</span>
              <span className={styles.meta}>
                <span title={entry.addedAt}>{ago(entry.addedAt, now)}</span>
                {entry.runId && <Link to={`/runs/${entry.runId}`}>open run</Link>}
              </span>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

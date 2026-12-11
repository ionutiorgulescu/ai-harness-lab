import type { ReactNode } from 'react';
import { Link, NavLink } from 'react-router';
import type { RunStatus } from '../api/types';
import { DataStatus } from './DataStatus';
import ui from './ui.module.css';
import styles from './Header.module.css';

export interface Metric {
  label: string;
  value: string;
}

/** The top bar: the question on screen, its figures, its status, and what can be done to it. */
export function Header({
  question,
  status,
  metrics = [],
  action,
}: {
  question?: string;
  status?: RunStatus;
  metrics?: readonly Metric[];
  action?: ReactNode;
}) {
  return (
    <header className={`${ui.panel} ${styles.header}`}>
      <Link to="/" className={styles.brand} aria-label="New question">
        HARNESS<b>{'//'}</b>RUN
      </Link>
      <h1 className={styles.question}>{question ?? 'Ask the research agent about a US stock'}</h1>
      <dl className={styles.metrics}>
        {metrics.map((metric) => (
          <div key={metric.label}>
            <dt className={ui.label}>{metric.label}</dt>
            <dd>{metric.value}</dd>
          </div>
        ))}
      </dl>
      {action}
      <DataStatus />
      <NavLink to="/portfolio" className={() => styles.nav}>
        PORTFOLIO
      </NavLink>
      {status && (
        <span className={ui.chip} data-status={status} role="status">
          {status.replace('_', ' ')}
        </span>
      )}
    </header>
  );
}

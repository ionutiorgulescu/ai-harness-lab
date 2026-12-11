import { useEffect } from 'react';
import { useThread } from '../app/thread';
import ui from '../shared/ui.module.css';
import { Header } from '../shared/Header';
import layout from '../shared/page.module.css';

const EXAMPLES = [
  "What was KO's maximum drawdown in 2022, and how volatile was it?",
  'Compare the total return of AAPL and MSFT in 2023.',
  "Is NVDA's price above its 200-day moving average?",
];

/**
 * `/`: nothing asked yet, a new conversation ("+ new" leads here). The question box is at the
 * bottom of every page.
 */
export function HomePage() {
  const { clear } = useThread();
  useEffect(clear, [clear]);
  return (
    <main className={layout.page}>
      <Header />
      <section className={`${ui.panel} ${layout.message}`}>
        <h2 className={ui.label}>Start a run</h2>
        <p>
          Ask about a US stock in the box below. The agent works in the background; you&apos;ll see
          each model call, tool call and save as it happens, and the answer at the end.
        </p>
        <p className={ui.label}>For example</p>
        <ul className={layout.examples}>
          {EXAMPLES.map((example) => (
            <li key={example}>{example}</li>
          ))}
        </ul>
      </section>
    </main>
  );
}

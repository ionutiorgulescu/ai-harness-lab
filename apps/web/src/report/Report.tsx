import type { Run } from '../api/types';
import { PriceChart } from './PriceChart';
import { chartsOf, sourcesOf } from './evidence';
import { Sources } from './Sources';
import styles from './Report.module.css';

/** Below an answer: charts of the prices the run used, and the sources of its facts. */
export function Report({ run }: { run: Run }) {
  const charts = chartsOf(run);
  const sources = sourcesOf(run);
  if (charts.length === 0 && sources.length === 0) return null;
  return (
    <div className={styles.report}>
      {charts.map((chart) => (
        <PriceChart key={`${chart.from}/${chart.to}`} chart={chart} />
      ))}
      {sources.length > 0 && <Sources runId={run.id} sources={sources} />}
    </div>
  );
}

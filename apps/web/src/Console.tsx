import { Route, Routes } from 'react-router';
import { RunsRail } from './list/RunsRail';
import { Composer } from './runs/Composer';
import { HomePage } from './runs/HomePage';
import { RunPage } from './runs/RunPage';
import styles from './Console.module.css';

/** The console inside its providers: the runs on the left, the page, the question box below. */
export function Console() {
  return (
    <div className={styles.console}>
      <RunsRail />
      <div className={styles.page}>
        <Routes>
          <Route path="/" element={<HomePage />} />
          <Route path="/runs/:id" element={<RunPage />} />
        </Routes>
      </div>
      <Composer />
    </div>
  );
}

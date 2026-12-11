import { Route, Routes } from 'react-router';
import { RunsRail } from '../rail/RunsRail';
import { Composer } from '../composer/Composer';
import { HomePage } from '../home/HomePage';
import { PortfolioPage } from '../portfolio/PortfolioPage';
import { RunPage } from '../run/RunPage';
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
          <Route path="/portfolio" element={<PortfolioPage />} />
        </Routes>
      </div>
      <Composer />
    </div>
  );
}

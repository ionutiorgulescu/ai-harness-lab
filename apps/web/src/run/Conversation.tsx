import { useQuery } from '@tanstack/react-query';
import Markdown from 'react-markdown';
import { Link } from 'react-router';
import { getRun } from '../api/client';
import type { Run } from '../api/types';
import ui from '../shared/ui.module.css';
import styles from './Conversation.module.css';
import { Report } from '../report/Report';
import { ApprovalCard } from './ApprovalCard';
import { StepList } from './StepList';

/** The questions asked in this tab and their answers; the one on screen is highlighted. */
export function Conversation({
  runIds,
  activeId,
}: {
  runIds: readonly string[];
  activeId: string;
}) {
  return (
    <section className={`${ui.panel} ${styles.conversation}`} aria-label="Conversation">
      <h2 className={ui.label}>Conversation</h2>
      {runIds.map((id) => (
        <Exchange key={id} runId={id} active={id === activeId} />
      ))}
    </section>
  );
}

function Exchange({ runId, active }: { runId: string; active: boolean }) {
  const { data: run, error } = useQuery({
    queryKey: ['run', runId],
    queryFn: () => getRun(runId),
  });
  if (error) {
    return <p className={styles.problem}>{error.message}</p>;
  }
  if (!run) return null;
  return (
    <div className={styles.exchange} data-active={active}>
      <div className={`${styles.message} ${styles.you}`}>
        <div className={styles.who}>
          YOU
          {!active && (
            <Link className={styles.open} to={`/runs/${run.id}`}>
              open run
            </Link>
          )}
        </div>
        <p className={styles.text}>{run.question}</p>
      </div>
      <div className={`${styles.message} ${styles.agent}`}>
        <div className={styles.who}>AGENT · {agentLabel(run)}</div>
        <Reply run={run} />
        {run.steps.length > 0 && <StepList steps={run.steps} />}
      </div>
    </div>
  );
}

function agentLabel(run: Run): string {
  const steps = run.steps.length === 1 ? '1 STEP' : `${run.steps.length} STEPS`;
  return `${run.status.replace('_', ' ').toUpperCase()} · ${steps}`;
}

function Reply({ run }: { run: Run }) {
  switch (run.status) {
    case 'queued':
    case 'running':
      return (
        <span className={styles.typing} aria-label="The agent is working">
          <span />
          <span />
          <span />
        </span>
      );
    case 'awaiting_approval':
      return run.pendingApproval ? (
        <ApprovalCard runId={run.id} approval={run.pendingApproval} />
      ) : (
        <p className={styles.text}>Waiting for a person to approve a call.</p>
      );
    case 'answered':
      // The answer is Markdown written by the model: rendered without raw HTML, so it can't
      // inject markup or scripts.
      return (
        <>
          <div className={styles.answer}>
            <Markdown>{run.answer ?? ''}</Markdown>
          </div>
          <Report run={run} />
        </>
      );
    case 'stopped':
      return (
        <p className={styles.text}>
          Stopped without an answer: <code>{run.stopReason}</code>
          {run.detail ? ` (${run.detail})` : ''}.
        </p>
      );
    case 'cancelled':
      return <p className={styles.text}>Cancelled before it finished.</p>;
    case 'failed':
      return (
        <p className={styles.text}>The run failed (a bug on our side; the log has details).</p>
      );
  }
}

import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useId, useState } from 'react';
import { decideApproval } from '../api/client';
import type { Decision, PendingApproval } from '../api/types';
import ui from '../shared/ui.module.css';
import { action, details } from './approval';
import styles from './ApprovalCard.module.css';

const MAX_NOTE = 500; // as the API allows

/**
 * The call a paused run waits on, for a person to approve or deny, with an optional note the
 * model reads on a denial. The answer is the run, queued again: it replaces the cached run, and
 * the page carries on live from its events.
 */
export function ApprovalCard({ runId, approval }: { runId: string; approval: PendingApproval }) {
  const queryClient = useQueryClient();
  const noteId = useId();
  const [note, setNote] = useState('');
  const decide = useMutation({
    mutationFn: (decision: Decision) => decideApproval(runId, decision, note.trim() || undefined),
    onSuccess: (run) => {
      queryClient.setQueryData(['run', runId], run);
    },
  });

  return (
    <section className={styles.card} aria-label="Approval">
      <h3 className={ui.label}>Waiting for you</h3>
      <p className={styles.action}>{action(approval.tool, approval.arguments)}</p>
      <p className={styles.reason}>{approval.reason}.</p>
      <dl className={styles.args}>
        {[
          ['rule', approval.rule] as const,
          ['tool', approval.tool] as const,
          ...details(approval.arguments),
        ].map(([name, value]) => (
          <div key={name} className={styles.arg}>
            <dt>{name}</dt>
            <dd>{value}</dd>
          </div>
        ))}
      </dl>
      <label className={styles.noteLabel} htmlFor={noteId}>
        Note for the agent (optional)
      </label>
      <textarea
        id={noteId}
        className={styles.note}
        rows={2}
        maxLength={MAX_NOTE}
        value={note}
        placeholder="e.g. Only half today"
        disabled={decide.isPending}
        onChange={(event) => {
          setNote(event.target.value);
        }}
      />
      <div className={styles.buttons}>
        <button
          type="button"
          className={ui.button}
          disabled={decide.isPending}
          onClick={() => {
            decide.mutate('approve');
          }}
        >
          APPROVE
        </button>
        <button
          type="button"
          className={ui.danger}
          disabled={decide.isPending}
          onClick={() => {
            decide.mutate('deny');
          }}
        >
          DENY
        </button>
      </div>
      {decide.error && (
        <p className={styles.problem} role="alert">
          {decide.error.message}
        </p>
      )}
    </section>
  );
}

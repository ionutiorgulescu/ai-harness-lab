import type { Step } from '../api/types';
import styles from './Conversation.module.css';

/** How the answer was reached: each model call and the tools it used, folded away by default. */
export function StepList({ steps }: { steps: readonly Step[] }) {
  return (
    <details className={styles.steps}>
      <summary>How it got there</summary>
      <ol>
        {steps.map((step) => (
          <li key={step.number}>
            <span className={styles.stepHead}>
              step {step.number} · {step.model} · {step.finishReason} ·{' '}
              {step.usage.promptTokens + step.usage.completionTokens} tokens
            </span>
            {step.toolCalls.map((call) => (
              <details key={call.id} className={styles.call}>
                <summary>
                  {call.tool} <span data-status={call.status}>{call.status}</span> ·{' '}
                  {call.rule === undefined ? `${call.elapsedMs} ms` : `rule ${call.rule}`}
                </summary>
                <pre>{JSON.stringify(call.arguments, null, 2)}</pre>
                <pre>{call.observation}</pre>
              </details>
            ))}
          </li>
        ))}
      </ol>
    </details>
  );
}

import type { RunEvent } from '../api/types';
import { seconds } from '../shared/format';
import { processOf } from './events';

export type Tone = 'info' | 'start' | 'model' | 'tool' | 'ok' | 'bad';

function attemptNote(attempt: number): string {
  return attempt > 1 ? ` · attempt ${attempt}` : '';
}

/** One line of the event feed: what happened, in figures. */
export function describe(event: RunEvent): { title: string; detail: string; tone: Tone } {
  switch (event.type) {
    case 'run.created':
      return {
        title: 'run.created',
        detail: `prompt ${event.data.promptId} · ${event.data.tools} tools`,
        tone: 'info',
      };
    case 'model.started':
      return {
        title: 'model.started',
        detail: `step ${event.data.step} · pid ${processOf(event.data.worker)}${attemptNote(event.data.attempt)}`,
        tone: event.data.attempt > 1 ? 'bad' : 'start',
      };
    case 'tool.started':
      return {
        title: 'tool.started',
        detail: `${event.data.tool} · pid ${processOf(event.data.worker)}${attemptNote(event.data.attempt)}`,
        tone: event.data.attempt > 1 ? 'bad' : 'start',
      };
    case 'model.replied': {
      const d = event.data;
      const calls = d.toolCalls === 1 ? '1 tool call' : `${d.toolCalls} tool calls`;
      return {
        title: 'model.replied',
        detail: `step ${d.step} · ${d.finishReason} · ${calls} · ${d.promptTokens} + ${d.completionTokens} tokens · ${d.ms} ms`,
        tone: 'model',
      };
    }
    case 'tool.finished': {
      const d = event.data;
      return {
        title: 'tool.finished',
        detail:
          d.rule === undefined
            ? `${d.tool} · ${d.status} · ${d.ms} ms`
            : `${d.tool} · ${d.status} by ${d.rule}`,
        tone: d.status === 'SUCCEEDED' ? 'tool' : 'bad',
      };
    }
    case 'run.finished': {
      const d = event.data;
      const reason = d.reason === undefined ? '' : ` (${d.reason})`;
      return {
        title: 'run.finished',
        detail: `${d.status}${reason} · ${d.steps} steps · ${d.tokens} tokens · active ${seconds(d.activeMs)}`,
        tone: d.status === 'answered' ? 'ok' : 'bad',
      };
    }
    case 'approval.requested':
      return {
        title: 'approval.requested',
        detail: `${event.data.tool} · waits for a person · rule ${event.data.rule}`,
        tone: 'start',
      };
    case 'approval.decided':
      return {
        title: 'approval.decided',
        detail: `${event.data.tool} · ${event.data.decision === 'approve' ? 'approved' : 'denied'} by a person`,
        tone: event.data.decision === 'approve' ? 'ok' : 'bad',
      };
    case 'run.cancelled':
      return { title: 'run.cancelled', detail: 'stopped on request', tone: 'bad' };
    case 'run.failed':
      return {
        title: 'run.failed',
        detail: `${event.data.reason} · ${event.data.attempts} attempts`,
        tone: 'bad',
      };
  }
}

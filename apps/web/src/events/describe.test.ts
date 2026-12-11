import { describe as group, expect, it } from 'vitest';
import type { RunEvent } from '../api/types';
import { EVENTS, KILLED } from '../test/fixtures';
import { found } from '../test/render';
import { describe } from './describe';

group('describe', () => {
  it('says what each event means, in figures', () => {
    expect(EVENTS.map((event) => describe(event).detail)).toEqual([
      'prompt research-agent@v3 · 9 tools',
      'step 1 · pid 97327',
      'step 1 · TOOL_CALLS · 1 tool call · 1551 + 52 tokens · 5070 ms',
      'get_risk_stats · pid 97327',
      'get_risk_stats · SUCCEEDED · 11 ms',
      'step 2 · pid 97327',
      'step 2 · STOP · 0 tool calls · 1805 + 99 tokens · 2710 ms',
      'answered · 2 steps · 3507 tokens · active 7.9 s',
    ]);
  });

  it('says which policy rule refused a call', () => {
    const denied: RunEvent = {
      seq: 9,
      type: 'tool.finished',
      createdAt: '2026-12-10T09:30:09.000Z',
      data: {
        step: 3,
        callId: 'call_6',
        tool: 'record_trade',
        status: 'DENIED',
        ms: 0,
        rule: 'write-budget',
      },
    };
    expect(describe(denied)).toEqual({
      title: 'tool.finished',
      detail: 'record_trade · DENIED by write-budget',
      tone: 'bad',
    });
  });

  it('says when a call waits for a person, and what they decided', () => {
    const at = '2026-12-10T09:30:09.000Z';
    expect(
      describe({
        seq: 9,
        type: 'approval.requested',
        createdAt: at,
        data: { step: 1, callId: 'call_1', tool: 'record_trade', rule: 'money-needs-approval' },
      }),
    ).toEqual({
      title: 'approval.requested',
      detail: 'record_trade · waits for a person · rule money-needs-approval',
      tone: 'start',
    });
    const decided = (decision: 'approve' | 'deny') =>
      describe({
        seq: 10,
        type: 'approval.decided',
        createdAt: at,
        data: { callId: 'call_1', tool: 'record_trade', decision },
      });
    expect(decided('approve')).toMatchObject({
      detail: 'record_trade · approved by a person',
      tone: 'ok',
    });
    expect(decided('deny')).toMatchObject({
      detail: 'record_trade · denied by a person',
      tone: 'bad',
    });
  });

  it('flags a piece started again by another process', () => {
    const restarted = describe(found(KILLED.at(-1), 'the restarted piece'));
    expect(restarted).toEqual({
      title: 'model.started',
      detail: 'step 2 · pid 97404 · attempt 2',
      tone: 'bad',
    });
  });

  it('marks failures', () => {
    expect(
      describe({
        seq: 9,
        type: 'tool.finished',
        createdAt: '2026-12-10T09:30:00Z',
        data: { step: 1, callId: 'c', tool: 'run_python', status: 'CRASHED', ms: 3 },
      }).tone,
    ).toBe('bad');
  });
});

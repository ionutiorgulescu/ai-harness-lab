import type { Run, RunEvent } from '../api/types';

export const RUN_ID = '58eca6cf-1f0e-4d2b-9a43-3f1f2b6f9d11';
const T0 = Date.parse('2026-12-10T09:30:00.000Z');
const at = (ms: number) => new Date(T0 + ms).toISOString();

export function run(overrides: Partial<Run> = {}): Run {
  return {
    id: RUN_ID,
    question: "What was KO's maximum drawdown in 2022?",
    status: 'running',
    steps: [],
    usage: { promptTokens: 0, completionTokens: 0 },
    createdAt: at(0),
    ...overrides,
  };
}

/** The events of the KO run from the 4.1 demo: a tool call, then the answer. */
export const EVENTS: RunEvent[] = [
  {
    seq: 1,
    type: 'run.created',
    createdAt: at(100),
    data: { promptId: 'research-agent@v3', tools: 9 },
  },
  {
    seq: 2,
    type: 'model.started',
    createdAt: at(120),
    data: { step: 1, worker: '97327-a1b2c3d4', attempt: 1 },
  },
  {
    seq: 3,
    type: 'model.replied',
    createdAt: at(5200),
    data: {
      step: 1,
      model: 'qwen3:8b',
      finishReason: 'TOOL_CALLS',
      toolCalls: 1,
      promptTokens: 1551,
      completionTokens: 52,
      ms: 5070,
    },
  },
  {
    seq: 4,
    type: 'tool.started',
    createdAt: at(5215),
    data: {
      step: 1,
      callId: 'call_1',
      tool: 'get_risk_stats',
      worker: '97327-a1b2c3d4',
      attempt: 1,
    },
  },
  {
    seq: 5,
    type: 'tool.finished',
    createdAt: at(5230),
    data: { step: 1, callId: 'call_1', tool: 'get_risk_stats', status: 'SUCCEEDED', ms: 11 },
  },
  {
    seq: 6,
    type: 'model.started',
    createdAt: at(5240),
    data: { step: 2, worker: '97327-a1b2c3d4', attempt: 1 },
  },
  {
    seq: 7,
    type: 'model.replied',
    createdAt: at(7960),
    data: {
      step: 2,
      model: 'qwen3:8b',
      finishReason: 'STOP',
      toolCalls: 0,
      promptTokens: 1805,
      completionTokens: 99,
      ms: 2710,
    },
  },
  {
    seq: 8,
    type: 'run.finished',
    createdAt: at(7970),
    data: { status: 'answered', steps: 2, tokens: 3507, activeMs: 7870 },
  },
];

/** The same run, killed during its second model call: another process starts it again. */
export const KILLED: RunEvent[] = [
  ...EVENTS.slice(0, 6),
  {
    seq: 7,
    type: 'model.started',
    createdAt: at(21_000),
    data: { step: 2, worker: '97404-e5f6a7b8', attempt: 2 },
  },
];

/**
 * A stand-in for the browser's EventSource: tests push events into it as the server would.
 * Every instance is kept, so a test can find the one a component opened.
 */
export class FakeEventSource {
  static readonly CONNECTING = 0;
  static readonly OPEN = 1;
  static readonly CLOSED = 2;
  static instances: FakeEventSource[] = [];

  readyState = FakeEventSource.CONNECTING;
  onopen: (() => void) | null = null;
  onerror: (() => void) | null = null;
  private readonly listeners = new Map<string, ((message: MessageEvent<string>) => void)[]>();

  constructor(readonly url: string) {
    FakeEventSource.instances.push(this);
  }

  addEventListener(type: string, listener: (message: MessageEvent<string>) => void): void {
    this.listeners.set(type, [...(this.listeners.get(type) ?? []), listener]);
  }

  close(): void {
    this.readyState = FakeEventSource.CLOSED;
  }

  open(): void {
    this.readyState = FakeEventSource.OPEN;
    this.onopen?.();
  }

  /** Delivers an event as the server sends it: named by type, its id the seq, its data JSON. */
  emit(event: RunEvent): void {
    const message = new MessageEvent(event.type, {
      data: JSON.stringify(event),
      lastEventId: String(event.seq),
    });
    for (const listener of this.listeners.get(event.type) ?? []) listener(message);
  }
}

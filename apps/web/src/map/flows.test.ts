import { describe, expect, it } from 'vitest';
import type { RunEvent } from '../api/types';
import { EVENTS, KILLED } from '../test/fixtures';
import { found } from '../test/render';
import { hops, mapState } from './flows';

const event = (seq: number) => found(EVENTS[seq - 1], `event ${seq}`);

describe('hops', () => {
  it('sends a model call out through the gateway to Ollama, after saving that it started', () => {
    expect(hops(event(2)).map((hop) => `${hop.edge}${hop.back ? ' ←' : ''}`)).toEqual([
      'api-postgres',
      'browser-api ←',
      'api-gateway',
      'gateway-ollama',
    ]);
  });

  it('brings the reply back, then saves it and streams it', () => {
    expect(hops(event(3)).map((hop) => `${hop.edge}${hop.back ? ' ←' : ''}`)).toEqual([
      'gateway-ollama ←',
      'api-gateway ←',
      'api-postgres',
      'browser-api ←',
    ]);
  });

  it('runs market tools against Postgres and run_python in the sandbox', () => {
    expect(hops(event(4)).at(-1)).toEqual({ edge: 'api-postgres', back: false, traffic: 'tool' });
    const python: RunEvent = {
      seq: 9,
      type: 'tool.started',
      createdAt: '2026-12-10T09:30:06.000Z',
      data: { step: 2, callId: 'call_2', tool: 'run_python', worker: '97327-a1b2c3d4', attempt: 1 },
    };
    expect(hops(python).at(-1)).toEqual({ edge: 'api-sandbox', back: false, traffic: 'tool' });
  });
});

describe('hops of a denied call', () => {
  it('sends nothing back from the tool, which never ran', () => {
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
    expect(hops(denied).map((hop) => hop.edge)).toEqual(['api-postgres', 'browser-api']);
  });
});

describe('mapState', () => {
  it('shows Ollama thinking between model.started and model.replied', () => {
    const state = mapState(EVENTS.slice(0, 2));
    expect([...state.busy]).toEqual(['api', 'gateway', 'ollama']);
    expect(state.thinking).toBe(true);
    expect(state.process).toBe('97327');
  });

  it('shows the tool target busy while a tool runs', () => {
    expect([...mapState(EVENTS.slice(0, 4)).busy]).toEqual(['api', 'postgres']);
  });

  it('is idle once the run has finished, and knows the model', () => {
    const state = mapState(EVENTS);
    expect(state.busy.size).toBe(0);
    expect(state.finished).toBe(true);
    expect(state.model).toBe('qwen3:8b');
  });

  it('notices when another process takes the run over', () => {
    const state = mapState(KILLED);
    expect(state.takeover).toEqual({ from: '97327', to: '97404' });
    expect(state.process).toBe('97404');
    expect(state.attempt).toBe(2);
    expect(state.thinking).toBe(true);
  });
});

import type { Run, ToolCall, ToolStatus } from '../api/types';
import { run } from '../test/fixtures';

/** A tool call that returned `result` (as JSON, the way our tools write it). */
export function call(
  id: string,
  tool: string,
  result: unknown,
  status: ToolStatus = 'SUCCEEDED',
): ToolCall {
  return {
    id,
    tool,
    arguments: {},
    status,
    observation: typeof result === 'string' ? result : JSON.stringify(result),
    elapsedMs: 5,
  };
}

/** An answered run whose one step made these calls. */
export function answered(calls: ToolCall[], answer = 'Done.'): Run {
  return run({
    status: 'answered',
    answer,
    steps: [
      {
        number: 1,
        model: 'qwen3:8b',
        content: '',
        finishReason: 'TOOL_CALLS',
        toolCalls: calls,
        usage: { promptTokens: 100, completionTokens: 10 },
      },
    ],
  });
}

export const KO_2022 = { symbol: 'KO', from: '2022-01-01', to: '2022-12-31' };
export const PEP_2022 = { symbol: 'PEP', from: '2022-01-01', to: '2022-12-31' };
export const KO_RISK = {
  ...KO_2022,
  maxDrawdown: {
    pct: -16.2,
    peak: { date: '2022-04-25', price: 66.2 },
    trough: { date: '2022-09-30', price: 55.5 },
  },
};

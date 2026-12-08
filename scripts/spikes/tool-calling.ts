/**
 * Spike: how reliably do local Ollama models produce correct tool calls?
 *
 *   node scripts/spikes/tool-calling.ts --models qwen3:8b,qwen3:14b [--runs 3] [--think]
 *
 * Sends a fixed set of agent-like prompts with our market tools attached and scores each
 * response: is the call well-formed, is it the right tool, are the arguments right, and
 * does the model correctly *not* call a tool when none is needed. Read-only: talks only
 * to the local Ollama server. Prints a Markdown table to paste into docs.
 *
 * This is a throwaway measurement, not product code: block 1.2 builds the real provider.
 */
import { parseArgs } from 'node:util';

// --- Tools offered to the model (mirrors the plan's market tools) -------------------

const TOOLS = [
  {
    type: 'function',
    function: {
      name: 'get_quote',
      description: 'Latest price and previous close for one ticker.',
      parameters: {
        type: 'object',
        properties: { symbol: { type: 'string', description: 'Ticker, e.g. AAPL' } },
        required: ['symbol'],
      },
    },
  },
  {
    type: 'function',
    function: {
      name: 'get_prices',
      description: 'Daily price bars for one ticker between two dates (inclusive).',
      parameters: {
        type: 'object',
        properties: {
          symbol: { type: 'string' },
          from: { type: 'string', description: 'Start date, YYYY-MM-DD' },
          to: { type: 'string', description: 'End date, YYYY-MM-DD' },
        },
        required: ['symbol', 'from', 'to'],
      },
    },
  },
  {
    type: 'function',
    function: {
      name: 'get_financials',
      description: 'Income statement, balance sheet and cash flow lines for one ticker.',
      parameters: {
        type: 'object',
        properties: {
          symbol: { type: 'string' },
          period: { type: 'string', enum: ['annual', 'quarterly'] },
        },
        required: ['symbol', 'period'],
      },
    },
  },
  {
    type: 'function',
    function: {
      name: 'get_key_stats',
      description: 'Valuation and profitability ratios (P/E, margins, beta...) for one ticker.',
      parameters: {
        type: 'object',
        properties: { symbol: { type: 'string' } },
        required: ['symbol'],
      },
    },
  },
] as const;

type ToolName = (typeof TOOLS)[number]['function']['name'];

interface ToolCall {
  name: string;
  arguments: Record<string, unknown>;
}

interface Case {
  id: string;
  prompt: string;
  /** Expected calls (order-insensitive); empty means "answer without tools". */
  expect: { name: ToolName; args: Record<string, string> }[];
}

const CASES: Case[] = [
  {
    id: 'single-tool',
    prompt: "What is Apple's latest stock price?",
    expect: [{ name: 'get_quote', args: { symbol: 'AAPL' } }],
  },
  {
    id: 'pick-tool',
    prompt: "Show me Microsoft's annual revenue over the last few years.",
    expect: [{ name: 'get_financials', args: { symbol: 'MSFT', period: 'annual' } }],
  },
  {
    id: 'date-args',
    prompt: 'I need daily prices for NVDA from 2024-01-01 to 2024-03-31.',
    expect: [
      { name: 'get_prices', args: { symbol: 'NVDA', from: '2024-01-01', to: '2024-03-31' } },
    ],
  },
  {
    id: 'two-calls',
    prompt: 'Compare the P/E ratios of Coca-Cola (KO) and PepsiCo (PEP).',
    expect: [
      { name: 'get_key_stats', args: { symbol: 'KO' } },
      { name: 'get_key_stats', args: { symbol: 'PEP' } },
    ],
  },
  {
    id: 'no-tool',
    prompt: 'In one sentence, what does a P/E ratio measure?',
    expect: [],
  },
];

const SYSTEM_PROMPT =
  'You are an equity research assistant. Use the provided tools to get market data; ' +
  'never invent numbers. If the question needs no data, answer directly without tools.';

// --- Ollama call -------------------------------------------------------------------

interface ChatResult {
  calls: ToolCall[];
  malformed: string | null;
  content: string;
  latencyMs: number;
  tokensPerSecond: number | null;
}

async function chat(
  baseUrl: string,
  model: string,
  prompt: string,
  think: boolean,
): Promise<ChatResult> {
  const started = performance.now();
  const response = await fetch(`${baseUrl}/api/chat`, {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify({
      model,
      stream: false,
      think,
      options: { temperature: 0 },
      messages: [
        { role: 'system', content: SYSTEM_PROMPT },
        { role: 'user', content: prompt },
      ],
      tools: TOOLS,
    }),
  });
  if (!response.ok) throw new Error(`Ollama ${response.status}: ${await response.text()}`);

  const body = (await response.json()) as {
    message?: {
      content?: string;
      tool_calls?: { function?: { name?: unknown; arguments?: unknown } }[];
    };
    eval_count?: number;
    eval_duration?: number;
  };
  const latencyMs = performance.now() - started;
  const tokensPerSecond =
    body.eval_count && body.eval_duration ? body.eval_count / (body.eval_duration / 1e9) : null;

  const calls: ToolCall[] = [];
  let malformed: string | null = null;
  for (const raw of body.message?.tool_calls ?? []) {
    const name = raw.function?.name;
    let args = raw.function?.arguments;
    if (typeof args === 'string') {
      const text = args;
      try {
        args = JSON.parse(text) as unknown;
      } catch {
        malformed = `arguments are not valid JSON: ${text.slice(0, 60)}`;
        continue;
      }
    }
    if (
      typeof name !== 'string' ||
      typeof args !== 'object' ||
      args === null ||
      Array.isArray(args)
    ) {
      malformed = 'tool call missing a name or an arguments object';
      continue;
    }
    calls.push({ name, arguments: args as Record<string, unknown> });
  }
  return { calls, malformed, content: body.message?.content ?? '', latencyMs, tokensPerSecond };
}

// --- Scoring -----------------------------------------------------------------------

type Verdict =
  'pass' | 'wrong-tool' | 'wrong-args' | 'malformed' | 'missing-call' | 'unneeded-call';

function score(testCase: Case, result: ChatResult): Verdict {
  if (result.malformed) return 'malformed';
  if (testCase.expect.length === 0) return result.calls.length === 0 ? 'pass' : 'unneeded-call';
  if (result.calls.length === 0) return 'missing-call';

  const known = new Set<string>(TOOLS.map((tool) => tool.function.name));
  if (result.calls.some((call) => !known.has(call.name))) return 'wrong-tool';

  // Every expected call must be matched by a distinct actual call.
  const remaining = [...result.calls];
  for (const expected of testCase.expect) {
    const sameTool = remaining.filter((call) => call.name === expected.name);
    if (sameTool.length === 0) return 'wrong-tool';
    const match = sameTool.find((call) =>
      Object.entries(expected.args).every(([key, value]) => {
        const actual = call.arguments[key];
        return typeof actual === 'string' && actual.toUpperCase() === value.toUpperCase();
      }),
    );
    if (!match) return 'wrong-args';
    remaining.splice(remaining.indexOf(match), 1);
  }
  return 'pass';
}

// --- Main --------------------------------------------------------------------------

const { values } = parseArgs({
  options: {
    models: { type: 'string' },
    runs: { type: 'string', default: '3' },
    think: { type: 'boolean', default: false },
    'base-url': {
      type: 'string',
      default: process.env.OLLAMA_BASE_URL ?? 'http://127.0.0.1:11434',
    },
  },
});

if (!values.models) {
  process.stderr.write(
    'Usage: node scripts/spikes/tool-calling.ts --models qwen3:8b,qwen3:14b [--runs 3] [--think]\n',
  );
  process.exit(1);
}

const models = values.models.split(',').map((model) => model.trim());
const runs = Number(values.runs);
const rows: string[] = [];

for (const model of models) {
  const verdicts: Record<string, Verdict[]> = {};
  const latencies: number[] = [];
  const speeds: number[] = [];

  // Warm-up call so model load time doesn't count as latency.
  await chat(values['base-url'], model, 'Hi', values.think);

  for (const testCase of CASES) {
    verdicts[testCase.id] = [];
    for (let run = 0; run < runs; run++) {
      const result = await chat(values['base-url'], model, testCase.prompt, values.think);
      const verdict = score(testCase, result);
      verdicts[testCase.id]?.push(verdict);
      latencies.push(result.latencyMs);
      if (result.tokensPerSecond) speeds.push(result.tokensPerSecond);
      if (verdict !== 'pass') {
        process.stderr.write(
          `  ${model} ${testCase.id}: ${verdict} → ${JSON.stringify(result.calls)}${result.malformed ? ` (${result.malformed})` : ''}\n`,
        );
      }
    }
  }

  const all = Object.values(verdicts).flat();
  const passRate = all.filter((verdict) => verdict === 'pass').length / all.length;
  const perCase = CASES.map((testCase) => {
    const list = verdicts[testCase.id] ?? [];
    return `${list.filter((verdict) => verdict === 'pass').length}/${list.length}`;
  });
  const median = (values: number[]) =>
    [...values].sort((a, b) => a - b)[Math.floor(values.length / 2)] ?? 0;

  rows.push(
    `| ${model} | ${(passRate * 100).toFixed(0)}% | ${perCase.join(' | ')} | ${(median(latencies) / 1000).toFixed(1)}s | ${median(speeds).toFixed(0)} |`,
  );
  process.stderr.write(`done: ${model}\n`);
}

process.stdout.write(
  [
    `Tool-calling spike — ${runs} run(s) per case, temperature 0, thinking ${values.think ? 'on' : 'off'}`,
    '',
    `| Model | Pass | ${CASES.map((testCase) => testCase.id).join(' | ')} | Median latency | Tokens/s |`,
    `|---|---|${CASES.map(() => '---').join('|')}|---|---|`,
    ...rows,
    '',
  ].join('\n'),
);

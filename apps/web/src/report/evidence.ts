import type { Run, ToolCall } from '../api/types';

/**
 * What a report shows besides the answer, worked out from what the run actually did: the tool
 * calls that succeeded, their arguments and their results. Nothing here reads the model's text,
 * so a chart or a source can't be invented by the model.
 */

/** A drawdown the run measured: the dates `get_risk_stats` reported. */
export interface Drawdown {
  symbol: string;
  pct: number;
  peak: string;
  trough: string;
}

/** One chart: the symbols the run looked at over one period. */
export interface Chart {
  from: string;
  to: string;
  symbols: string[];
  drawdowns: Drawdown[];
}

/** One line of the Sources list. */
export interface Source {
  callId: string;
  tool: string;
  label: string;
  detail: string;
}

const LABELS: Readonly<Record<string, string>> = {
  get_prices: 'Prices',
  get_risk_stats: 'Risk stats',
  get_financials: 'Financials',
  get_key_stats: 'Key stats',
  get_quote: 'Quote',
  get_profile: 'Profile',
  get_news: 'News',
  list_tickers: 'Tickers',
  get_portfolio: 'Paper account',
  run_python: 'Computed',
};

/** The calls that succeeded, in the order they ran. */
function succeeded(run: Run): ToolCall[] {
  return run.steps.flatMap((step) => step.toolCalls).filter((call) => call.status === 'SUCCEEDED');
}

/** The tool's own result, which our tools write as JSON; `{}` if it isn't. */
function result(call: ToolCall): Record<string, unknown> {
  try {
    const parsed: unknown = JSON.parse(call.observation);
    return parsed !== null && typeof parsed === 'object' ? (parsed as Record<string, unknown>) : {};
  } catch {
    return {};
  }
}

function text(value: unknown): string | undefined {
  return typeof value === 'string' && value !== '' ? value : undefined;
}

function date(value: unknown): string | undefined {
  const found = text(value);
  return found && /^\d{4}-\d{2}-\d{2}$/.test(found) ? found : undefined;
}

/** A point `{ date }` inside a result, as get_risk_stats writes its peak and trough. */
function pointDate(value: unknown): string | undefined {
  return value !== null && typeof value === 'object'
    ? date((value as Record<string, unknown>).date)
    : undefined;
}

/**
 * One chart per period the run's price calls covered (`get_prices`, `get_risk_stats`), with every
 * symbol it looked at over that period, so a comparison shares one chart. The symbol and period
 * are the ones the tool reported, after its own checks.
 */
export function chartsOf(run: Run): Chart[] {
  const charts = new Map<string, Chart>();
  for (const call of succeeded(run)) {
    if (call.tool !== 'get_prices' && call.tool !== 'get_risk_stats') continue;
    const out = result(call);
    const symbol = text(out.symbol);
    const from = date(out.from);
    const to = date(out.to);
    if (!symbol || !from || !to) continue;
    const key = `${from}/${to}`;
    const chart = charts.get(key) ?? { from, to, symbols: [], drawdowns: [] };
    charts.set(key, chart);
    if (!chart.symbols.includes(symbol)) chart.symbols.push(symbol);
    const drawdown = out.maxDrawdown as Record<string, unknown> | undefined;
    const peak = pointDate(drawdown?.peak);
    const trough = pointDate(drawdown?.trough);
    if (call.tool === 'get_risk_stats' && peak && trough && typeof drawdown?.pct === 'number') {
      chart.drawdowns.push({ symbol, pct: drawdown.pct, peak, trough });
    }
  }
  return [...charts.values()];
}

/**
 * What a call was about, from its result: "KO · 2022-01-01 → 2022-12-31". A call with no period
 * of its own (a quote, the news) says how recent the ticker's data was ("MSFT · data to
 * 2026-12-10"), and whether a failed refresh left older data.
 */
function detail(call: ToolCall): string {
  const out = result(call);
  const symbol = text(out.symbol);
  const from = date(out.from);
  const to = date(out.to);
  const asOf = date(out.dataAsOf);
  const parts = [
    symbol,
    from && to ? `${from} → ${to}` : undefined,
    !(from && to) && asOf ? `data to ${asOf}` : undefined,
    text(out.dataWarning) ? 'not refreshed' : undefined,
    text(out.period),
    call.tool === 'run_python' ? 'in the sandbox' : undefined,
    call.tool === 'get_risk_stats' ? 'from the same prices' : undefined,
  ];
  return parts.filter(Boolean).join(' · ');
}

/** The data the answer rests on: each call that read some, once (a repeat adds nothing). */
export function sourcesOf(run: Run): Source[] {
  const seen = new Set<string>();
  const sources: Source[] = [];
  for (const call of succeeded(run)) {
    const label = LABELS[call.tool];
    if (!label) continue; // changes, not data: orders, watchlist adds
    const line = { callId: call.id, tool: call.tool, label, detail: detail(call) };
    const key = `${line.tool}|${line.detail}`;
    if (seen.has(key)) continue;
    seen.add(key);
    sources.push(line);
  }
  return sources;
}

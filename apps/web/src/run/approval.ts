/**
 * A waiting tool call in words, for the approval card: what it would do ("Buy 10 KO") and its
 * arguments as label and value. A tool without a phrase here shows its name.
 */
export function action(tool: string, args: Readonly<Record<string, unknown>>): string {
  const symbol = text(args.symbol);
  switch (tool) {
    case 'place_paper_order': {
      const side = text(args.side);
      const verb = side === 'sell' ? 'Sell' : side === 'buy' ? 'Buy' : side;
      return `${verb} ${text(args.quantity)} ${symbol}`;
    }
    case 'add_to_watchlist':
      return `Watch ${symbol}`;
    default:
      return tool;
  }
}

export function details(args: Readonly<Record<string, unknown>>): [string, string][] {
  return Object.entries(args).map(([name, value]) => [name, text(value)]);
}

function text(value: unknown): string {
  if (typeof value === 'string') return value;
  if (typeof value === 'number' || typeof value === 'boolean') return String(value);
  if (value === undefined || value === null) return '';
  return JSON.stringify(value);
}

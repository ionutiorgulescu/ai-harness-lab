const USD = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' });
const PCT = new Intl.NumberFormat('en-US', {
  style: 'percent',
  minimumFractionDigits: 1,
  maximumFractionDigits: 1,
});

/** $1,234.56 */
export function usd(amount: number): string {
  return USD.format(amount);
}

/** A change with its sign: +$4.10, −$12.00, $0.00. */
export function signedUsd(amount: number): string {
  if (amount === 0) return USD.format(0);
  return `${amount > 0 ? '+' : '−'}${USD.format(Math.abs(amount))}`;
}

/** A share of a whole with its sign: +0.6%, −1.2%. `of` 0 gives no percentage. */
export function signedPct(part: number, of: number): string {
  if (of === 0) return '';
  const ratio = part / of;
  if (ratio === 0) return PCT.format(0);
  return `${ratio > 0 ? '+' : '−'}${PCT.format(Math.abs(ratio))}`;
}

/** Whether an amount is a gain, a loss or neither: drives the colour. */
export function trend(amount: number | undefined): 'up' | 'down' | 'flat' {
  if (amount === undefined || amount === 0) return 'flat';
  return amount > 0 ? 'up' : 'down';
}

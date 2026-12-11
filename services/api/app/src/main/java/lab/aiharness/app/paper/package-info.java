/**
 * Paper trading: a simulated account the agent can trade in, never a real brokerage. Orders fill
 * at the market-data snapshot's latest price; cash and positions are worked out from the orders.
 * {@code GET /portfolio} shows the account.
 */
@NullMarked
package lab.aiharness.app.paper;

import org.jspecify.annotations.NullMarked;

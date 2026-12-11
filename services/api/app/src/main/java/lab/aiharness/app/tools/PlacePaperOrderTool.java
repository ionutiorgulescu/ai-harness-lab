package lab.aiharness.app.tools;

import java.util.Locale;
import lab.aiharness.app.paper.PaperAccount;
import lab.aiharness.app.paper.Side;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.SideEffect;

/**
 * Buys or sells shares in the paper account. It moves (paper) money, so the policy pauses every
 * call for a person to approve; the account then checks the cash and the shares held.
 */
public final class PlacePaperOrderTool extends PaperTool {

    public static final String NAME = "place_paper_order";

    PlacePaperOrderTool(PaperAccount account) {
        super(
                account,
                NAME,
                "Buys or sells whole shares in the paper account (simulated money, never real) at the"
                        + " snapshot's latest price. Calling it sends the order to a person, who approves"
                        + " or declines it; there is nothing to ask first. Only when the user asks for"
                        + " this trade.",
                """
                {"type": "object",
                 "properties": {
                   "symbol": {"type": "string", "description": "Ticker, e.g. AAPL"},
                   "side": {"type": "string", "enum": ["buy", "sell"]},
                   "quantity": {"type": "integer", "minimum": 1, "description": "Whole shares"}},
                 "required": ["symbol", "side", "quantity"],
                 "additionalProperties": false}
                """,
                SideEffect.MONEY);
    }

    @Override
    Json run(Arguments arguments, String idempotencyKey) {
        String symbol = arguments.symbol();
        Side side = side(arguments.string("side"));
        int quantity = arguments.integer("quantity", 1, Integer.MAX_VALUE);
        PaperAccount.Placed placed = account.place(idempotencyKey, symbol, side, quantity);
        PaperAccount.Order order = placed.order();
        return JsonObject.builder()
                .put("orderId", order.id())
                .put("symbol", order.symbol())
                .put("side", order.side().wire())
                .put("quantity", order.quantity())
                .put("price", ToolJson.price(order.price()))
                .put("total", ToolJson.price(order.total()))
                .put("cash", ToolJson.price(placed.cash()))
                .put("sharesHeld", placed.sharesHeld())
                .put(
                        "note",
                        placed.alreadyPlaced()
                                ? "already placed by an earlier try of this call"
                                : "filled at the snapshot's latest price")
                .build();
    }

    private static Side side(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "buy" -> Side.BUY;
            case "sell" -> Side.SELL;
            default -> throw new ToolProblem("'side' must be \"buy\" or \"sell\", not '" + text + "'.");
        };
    }
}

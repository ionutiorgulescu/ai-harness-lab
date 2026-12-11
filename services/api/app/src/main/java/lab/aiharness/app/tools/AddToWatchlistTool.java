package lab.aiharness.app.tools;

import lab.aiharness.app.paper.PaperAccount;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.SideEffect;

/** Puts a ticker on the watchlist, with why. A write: it counts toward the run's budget. */
final class AddToWatchlistTool extends PaperTool {

    static final int MAX_REASON = 300;

    AddToWatchlistTool(PaperAccount account) {
        super(
                account,
                "add_to_watchlist",
                "Adds a ticker to the watchlist with a short reason, or updates the reason if it is"
                        + " there already. Only when the user asks to watch or track a ticker.",
                """
                {"type": "object",
                 "properties": {
                   "symbol": {"type": "string", "description": "Ticker, e.g. AAPL"},
                   "reason": {"type": "string", "maxLength": 300, "description": "Why, in a sentence"}},
                 "required": ["symbol", "reason"],
                 "additionalProperties": false}
                """,
                SideEffect.WRITE);
    }

    @Override
    Json run(Arguments arguments, String idempotencyKey) {
        String symbol = arguments.symbol();
        String reason = arguments.string("reason");
        if (reason.length() > MAX_REASON) {
            throw new ToolProblem("'reason' must be at most " + MAX_REASON + " characters.");
        }
        PaperAccount.Watched watched = account.watch(idempotencyKey, symbol, reason);
        return JsonObject.builder()
                .put("symbol", watched.entry().symbol())
                .put("reason", watched.entry().reason())
                .put("note", watched.added() ? "added to the watchlist" : "already on the watchlist: reason updated")
                .build();
    }
}

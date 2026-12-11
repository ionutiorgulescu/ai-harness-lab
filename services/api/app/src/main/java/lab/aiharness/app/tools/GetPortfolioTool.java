package lab.aiharness.app.tools;

import lab.aiharness.app.paper.PaperAccount;
import lab.aiharness.app.paper.Portfolio;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.ToolSpec;

/** The paper account as it stands: cash, positions and the watchlist. Reads only. */
final class GetPortfolioTool implements Tool {

    private static final ToolSpec SPEC = new ToolSpec(
            "get_portfolio",
            "The paper account (simulated money): cash, the shares held with their average cost,"
                    + " value and profit or loss at the snapshot's latest prices, and the watchlist.",
            ToolJson.object("""
                    {"type": "object", "properties": {}, "additionalProperties": false}
                    """));

    private final PaperAccount account;

    GetPortfolioTool(PaperAccount account) {
        this.account = account;
    }

    @Override
    public ToolSpec spec() {
        return SPEC;
    }

    @Override
    public ToolResult execute(JsonObject arguments) {
        Portfolio p = account.portfolio();
        return ToolResult.success(JsonObject.builder()
                .put("cash", ToolJson.price(p.cash()))
                .put("positionsValue", ToolJson.price(p.positionsValue()))
                .put("totalValue", ToolJson.price(p.totalValue()))
                .put("profitLoss", ToolJson.price(p.profitLoss()))
                .put("startingCash", ToolJson.price(p.startingCash()))
                .put(
                        "positions",
                        new JsonArray(p.positions().stream()
                                .<Json>map(position -> JsonObject.builder()
                                        .put("symbol", position.symbol())
                                        .put("shares", position.shares())
                                        .put("averageCost", ToolJson.price(position.averageCost()))
                                        .put("price", ToolJson.price(position.price()))
                                        .put("value", ToolJson.price(position.value()))
                                        .put("profitLoss", ToolJson.price(position.profitLoss()))
                                        .build())
                                .toList()))
                .put(
                        "watchlist",
                        new JsonArray(p.watchlist().stream()
                                .<Json>map(entry -> JsonObject.builder()
                                        .put("symbol", entry.symbol())
                                        .put("reason", entry.reason())
                                        .build())
                                .toList()))
                .build());
    }
}

package lab.aiharness.app.tools;

import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonObject;

final class ListTickersTool extends MarketTool {

    ListTickersTool(MarketQueries queries, LiveMarketData live) {
        super(
                queries,
                live,
                "list_tickers",
                "The tickers already in the data: symbol, name, type (EQUITY or ETF) and sector. Other US"
                        + " tickers may still be available: the other tools fetch a ticker the first time it is used.",
                """
                {"type": "object", "properties": {}, "additionalProperties": false}
                """);
    }

    @Override
    Json run(Arguments arguments) {
        return JsonObject.builder()
                .put(
                        "tickers",
                        new JsonArray(queries.tickers().stream()
                                .map(t -> (Json) JsonObject.builder()
                                        .put("symbol", t.symbol())
                                        .put("name", t.name())
                                        .put("type", t.quoteType())
                                        .put("sector", ToolJson.text(t.sector()))
                                        .build())
                                .toList()))
                .build();
    }
}

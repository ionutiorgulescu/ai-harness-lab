package lab.aiharness.app.tools;

import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;

final class GetKeyStatsTool extends MarketTool {

    GetKeyStatsTool(MarketQueries queries, LiveMarketData live) {
        super(
                queries,
                live,
                "get_key_stats",
                "Valuation and profitability figures for one ticker: market cap, P/E, P/B, beta,"
                        + " dividend yield, EPS, margins, growth, returns on equity and assets, debt,"
                        + " cash, 52-week range, next earnings date. Ratios are fractions (0.25 = 25%).",
                SYMBOL_ONLY);
    }

    @Override
    Json run(Arguments arguments) {
        String symbol = knownSymbol(arguments);
        return JsonObject.builder()
                .put("symbol", symbol)
                .put("keyStats", ToolJson.object(queries.keyStats(symbol).orElseThrow()))
                .build();
    }
}

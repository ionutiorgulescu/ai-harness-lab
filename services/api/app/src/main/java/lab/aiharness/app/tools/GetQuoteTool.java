package lab.aiharness.app.tools;

import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;

final class GetQuoteTool extends MarketTool {

    GetQuoteTool(MarketQueries queries, LiveMarketData live) {
        super(
                queries,
                live,
                "get_quote",
                "Latest price and previous close for one ticker, with the time of the quote. The"
                        + " data is a snapshot: 'latest' means when it was taken.",
                SYMBOL_ONLY);
    }

    @Override
    Json run(Arguments arguments) {
        String symbol = knownSymbol(arguments);
        var q = queries.quote(symbol).orElseThrow();
        return JsonObject.builder()
                .put("symbol", symbol)
                .put("price", ToolJson.number(q.price()))
                .put("previousClose", ToolJson.number(q.previousClose()))
                .put("currency", ToolJson.text(q.currency()))
                .put("marketTime", ToolJson.time(q.marketTime()))
                .build();
    }
}

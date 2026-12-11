package lab.aiharness.app.tools;

import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonObject;

final class GetProfileTool extends MarketTool {

    GetProfileTool(MarketQueries queries, LiveMarketData live) {
        super(
                queries,
                live,
                "get_profile",
                "Company profile for one ticker: name, sector, industry, country, employees and a"
                        + " business summary.",
                SYMBOL_ONLY);
    }

    @Override
    Json run(Arguments arguments) {
        var p = queries.profile(knownSymbol(arguments)).orElseThrow();
        return JsonObject.builder()
                .put("symbol", p.symbol())
                .put("name", p.name())
                .put("type", p.quoteType())
                .put("exchange", ToolJson.text(p.exchange()))
                .put("currency", ToolJson.text(p.currency()))
                .put("sector", ToolJson.text(p.sector()))
                .put("industry", ToolJson.text(p.industry()))
                .put("country", ToolJson.text(p.country()))
                .put("employees", ToolJson.number(p.employees()))
                .put("website", ToolJson.text(p.website()))
                .put("summary", ToolJson.text(p.summary()))
                .build();
    }
}

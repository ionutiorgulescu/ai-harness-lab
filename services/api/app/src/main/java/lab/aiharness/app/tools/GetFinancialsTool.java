package lab.aiharness.app.tools;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.Map;
import java.util.Set;
import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonObject;
import org.jspecify.annotations.Nullable;

final class GetFinancialsTool extends MarketTool {

    private static final Set<String> PERIODS = Set.of("annual", "quarterly");

    GetFinancialsTool(MarketQueries queries, LiveMarketData live) {
        super(
                queries,
                live,
                "get_financials",
                "Income statement, balance sheet and cash flow lines for one ticker, newest period"
                        + " first. Amounts are in the company's currency; lines the data lacks are"
                        + " left out.",
                """
                {"type": "object",
                 "properties": {
                   "symbol": {"type": "string", "description": "Ticker, e.g. AAPL"},
                   "period": {"type": "string", "enum": ["annual", "quarterly"]}},
                 "required": ["symbol", "period"],
                 "additionalProperties": false}
                """);
    }

    @Override
    Json run(Arguments arguments) {
        String symbol = knownSymbol(arguments);
        String period = arguments.string("period");
        if (!PERIODS.contains(period)) {
            throw new ToolProblem("'period' must be 'annual' or 'quarterly'.");
        }
        var statements = queries.statements(symbol, period);
        if (statements.isEmpty()) {
            throw new ToolProblem(symbol + " has no " + period + " financial statements (ETFs have none).");
        }
        return JsonObject.builder()
                .put("symbol", symbol)
                .put("period", period)
                .put(
                        "statements",
                        new JsonArray(statements.stream()
                                .map(GetFinancialsTool::statement)
                                .toList()))
                .build();
    }

    private static Json statement(Map<String, @Nullable Object> row) {
        var out = JsonObject.builder();
        row.forEach((column, value) -> {
            if (column.equals("symbol") || column.equals("period_type") || value == null) {
                return; // already said once, or missing from the data
            }
            String name = camelCase(column);
            switch (value) {
                case Date date -> out.put(name, date.toLocalDate().toString());
                case LocalDate date -> out.put(name, date.toString());
                case BigDecimal amount -> out.put(name, ToolJson.number(amount));
                default -> throw new IllegalStateException("Unexpected column type for " + column + ": " + value);
            }
        });
        return out.build();
    }

    private static String camelCase(String column) {
        StringBuilder name = new StringBuilder();
        boolean upper = false;
        for (int i = 0; i < column.length(); i++) {
            char c = column.charAt(i);
            if (c == '_') {
                upper = true;
            } else {
                name.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return name.toString();
    }
}

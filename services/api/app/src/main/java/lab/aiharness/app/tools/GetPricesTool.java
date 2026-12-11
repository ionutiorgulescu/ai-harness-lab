package lab.aiharness.app.tools;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.time.temporal.IsoFields;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.app.marketdata.MarketQueries.Bar;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;

/**
 * Prices over a period: a computed summary (returns, high, low) plus bars thinned to stay small.
 * The model reads the summary instead of doing arithmetic over hundreds of numbers.
 */
final class GetPricesTool extends MarketTool {

    private final InstantSource clock;

    /** Up to about three months: every trading day. */
    private static final int DAILY_UP_TO_DAYS = 92;
    /** Up to two years: one bar per week; longer: one per month. */
    private static final int WEEKLY_UP_TO_DAYS = 731;

    GetPricesTool(MarketQueries queries, LiveMarketData live, InstantSource clock) {
        super(
                queries,
                live,
                "get_prices",
                "Prices of one ticker over a period (a named one, or two dates, both included), with a summary: price"
                        + " change, total return including dividends, high and low. Returns are"
                        + " measured from the last close before 'from' to the last close up to 'to',"
                        + " so 2023-01-01 to 2023-12-31 is the full year 2023. Bars are daily up to 3"
                        + " months, weekly up to 2 years, monthly beyond.",
                """
                {"type": "object",
                 "properties": {
                   "symbol": {"type": "string", "description": "Ticker, e.g. AAPL"},
                   %s},
                 "required": ["symbol"],
                 "additionalProperties": false}
                """.formatted(Period.PROPERTIES));
        this.clock = clock;
    }

    @Override
    Json run(Arguments arguments) {
        String symbol = knownSymbol(arguments);
        Period period = Period.of(arguments, LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC));
        LocalDate from = period.from();
        LocalDate to = period.to();
        List<Bar> bars = queries.prices(symbol, from, to);
        if (bars.isEmpty()) {
            String coverage = queries.priceCoverage(symbol)
                    .map(c -> " The data covers " + c.first() + " to " + c.last() + ".")
                    .orElse("");
            throw new ToolProblem("No prices for " + symbol + " between " + from + " and " + to + "." + coverage);
        }
        // The period starts at the close before it; if the data begins inside it, at its first bar.
        Bar start = queries.lastBarBefore(symbol, from).orElse(bars.getFirst());
        Bar end = bars.getLast();
        Bar high = bars.stream().max(Comparator.comparing(Bar::high)).orElseThrow();
        Bar low = bars.stream().min(Comparator.comparing(Bar::low)).orElseThrow();

        long days = ChronoUnit.DAYS.between(from, to);
        String interval = days <= DAILY_UP_TO_DAYS ? "1d" : days <= WEEKLY_UP_TO_DAYS ? "1wk" : "1mo";

        JsonObject summary = JsonObject.builder()
                .put("start", point(start))
                .put("end", point(end))
                .put("priceChangePct", percentChange(start.close(), end.close()))
                .put("totalReturnPct", percentChange(start.adjClose(), end.adjClose()))
                .put(
                        "high",
                        JsonObject.builder()
                                .put("date", high.date().toString())
                                .put("price", ToolJson.price(high.high()))
                                .build())
                .put(
                        "low",
                        JsonObject.builder()
                                .put("date", low.date().toString())
                                .put("price", ToolJson.price(low.low()))
                                .build())
                .put("tradingDays", bars.size())
                .build();

        return JsonObject.builder()
                .put("symbol", symbol)
                .put("from", from.toString())
                .put("to", to.toString())
                .put("period", ToolJson.text(period.name()))
                .put("summary", summary)
                .put("interval", interval)
                .put(
                        "bars",
                        new JsonArray(thin(bars, interval).stream()
                                .map(bar -> bar(bar, interval))
                                .toList()))
                .build();
    }

    private static JsonObject point(Bar bar) {
        return JsonObject.builder()
                .put("date", bar.date().toString())
                .put("close", ToolJson.price(bar.close()))
                .put("adjClose", ToolJson.price(bar.adjClose()))
                .build();
    }

    /** (end / start - 1) as a percentage with two decimals, from the stored values. */
    private static Json percentChange(BigDecimal start, BigDecimal end) {
        BigDecimal ratio = end.divide(start, MathContext.DECIMAL64);
        return new JsonNumber(ratio.subtract(BigDecimal.ONE).movePointRight(2).setScale(2, RoundingMode.HALF_EVEN));
    }

    /** Weekly and monthly bars are the last trading day of each week or month. */
    private static List<Bar> thin(List<Bar> bars, String interval) {
        Function<Bar, Object> bucket = switch (interval) {
            case "1wk" ->
                bar -> List.of(
                        bar.date().get(IsoFields.WEEK_BASED_YEAR), bar.date().get(IsoFields.WEEK_OF_WEEK_BASED_YEAR));
            case "1mo" -> bar -> List.of(bar.date().getYear(), bar.date().getMonthValue());
            default -> Bar::date;
        };
        List<Bar> kept = new ArrayList<>();
        for (int i = 0; i < bars.size(); i++) {
            boolean lastOfBucket =
                    i == bars.size() - 1 || !bucket.apply(bars.get(i)).equals(bucket.apply(bars.get(i + 1)));
            if (lastOfBucket) {
                kept.add(bars.get(i));
            }
        }
        return kept;
    }

    private static Json bar(Bar bar, String interval) {
        var out = JsonObject.builder().put("date", bar.date().toString());
        if (interval.equals("1d")) {
            out.put("open", ToolJson.price(bar.open()))
                    .put("high", ToolJson.price(bar.high()))
                    .put("low", ToolJson.price(bar.low()));
        }
        return out.put("close", ToolJson.price(bar.close()))
                .put("adjClose", ToolJson.price(bar.adjClose()))
                .put("volume", bar.volume())
                .build();
    }
}

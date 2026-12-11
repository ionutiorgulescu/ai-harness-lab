package lab.aiharness.app.tools;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import lab.aiharness.app.marketdata.LiveMarketData;
import lab.aiharness.app.marketdata.MarketQueries;
import lab.aiharness.app.marketdata.MarketQueries.Bar;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonNull;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;

/**
 * Risk figures over a period, computed here and tested, because a small model writing them in
 * Python gets the formula wrong as often as right: maximum drawdown, volatility, best and worst
 * day. All from adjusted closes (dividends and splits included), on the same path as
 * {@code get_prices}: from the last close before the period to its last close.
 */
final class GetRiskStatsTool extends MarketTool {

    private final InstantSource clock;

    /** Trading days in a year, to annualize daily volatility. */
    private static final int TRADING_DAYS_PER_YEAR = 252;

    GetRiskStatsTool(MarketQueries queries, LiveMarketData live, InstantSource clock) {
        super(
                queries,
                live,
                "get_risk_stats",
                "Risk figures of one ticker over a period (a named one, or two dates, both included), from adjusted"
                        + " closes: maximum drawdown (the largest fall from a peak to a later"
                        + " trough, with their dates and when the price got back to the peak),"
                        + " annualized volatility, and the best and worst day. Measured from the"
                        + " last close before 'from', like get_prices.",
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
        List<Bar> inside = queries.prices(symbol, from, to);
        if (inside.isEmpty()) {
            String coverage = queries.priceCoverage(symbol)
                    .map(c -> " The data covers " + c.first() + " to " + c.last() + ".")
                    .orElse("");
            throw new ToolProblem("No prices for " + symbol + " between " + from + " and " + to + "." + coverage);
        }
        List<Bar> path = new ArrayList<>();
        queries.lastBarBefore(symbol, from).ifPresent(path::add);
        path.addAll(inside);

        List<DayReturn> days = dayReturns(path);
        var out = JsonObject.builder()
                .put("symbol", symbol)
                .put("from", from.toString())
                .put("to", to.toString())
                .put("period", ToolJson.text(period.name()))
                .put("start", path.getFirst().date().toString())
                .put("end", path.getLast().date().toString())
                .put("maxDrawdown", maxDrawdown(path))
                .put("volatilityPct", volatility(days))
                .put("tradingDays", inside.size());
        if (!days.isEmpty()) {
            DayReturn best = days.getFirst();
            DayReturn worst = days.getFirst();
            for (DayReturn day : days) {
                best = day.change().compareTo(best.change()) > 0 ? day : best;
                worst = day.change().compareTo(worst.change()) < 0 ? day : worst;
            }
            out.put("bestDay", best.json()).put("worstDay", worst.json());
        }
        return out.build();
    }

    /** The largest fall from a running peak, where it started and ended, and the recovery. */
    private static Json maxDrawdown(List<Bar> path) {
        Bar peak = path.getFirst();
        Bar worstPeak = peak;
        Bar worstTrough = peak;
        BigDecimal worst = BigDecimal.ZERO;
        for (Bar bar : path) {
            if (bar.adjClose().compareTo(peak.adjClose()) > 0) {
                peak = bar;
            }
            BigDecimal fall = change(peak.adjClose(), bar.adjClose());
            if (fall.compareTo(worst) < 0) {
                worst = fall;
                worstPeak = peak;
                worstTrough = bar;
            }
        }
        if (worst.signum() == 0) {
            return JsonObject.builder()
                    .put("pct", new JsonNumber(new BigDecimal("0.00")))
                    .put("note", "The price never fell below an earlier close in this period.")
                    .build();
        }
        Json recovered = JsonNull.INSTANCE;
        for (Bar bar : path) {
            if (bar.date().isAfter(worstTrough.date()) && bar.adjClose().compareTo(worstPeak.adjClose()) >= 0) {
                recovered = Json.of(bar.date().toString());
                break;
            }
        }
        return JsonObject.builder()
                .put("pct", percent(worst))
                .put("peak", point(worstPeak))
                .put("trough", point(worstTrough))
                .put("recoveredOn", recovered) // null: not back to the peak within the period
                .build();
    }

    /** Sample standard deviation of daily returns, times the square root of 252. */
    private static Json volatility(List<DayReturn> days) {
        if (days.size() < 2) {
            return JsonNull.INSTANCE;
        }
        double mean = days.stream()
                .mapToDouble(d -> d.change().doubleValue())
                .average()
                .orElseThrow();
        double variance = days.stream()
                        .mapToDouble(d -> Math.pow(d.change().doubleValue() - mean, 2))
                        .sum()
                / (days.size() - 1);
        double annual = Math.sqrt(variance) * Math.sqrt(TRADING_DAYS_PER_YEAR);
        return percent(BigDecimal.valueOf(annual));
    }

    private static List<DayReturn> dayReturns(List<Bar> path) {
        List<DayReturn> days = new ArrayList<>();
        for (int i = 1; i < path.size(); i++) {
            Bar bar = path.get(i);
            days.add(new DayReturn(bar.date(), change(path.get(i - 1).adjClose(), bar.adjClose())));
        }
        return days;
    }

    private record DayReturn(LocalDate date, BigDecimal change) {
        Json json() {
            return JsonObject.builder()
                    .put("date", date.toString())
                    .put("returnPct", percent(change))
                    .build();
        }
    }

    private static JsonObject point(Bar bar) {
        return JsonObject.builder()
                .put("date", bar.date().toString())
                .put("adjClose", ToolJson.price(bar.adjClose()))
                .build();
    }

    /** end / start - 1, unrounded. */
    private static BigDecimal change(BigDecimal start, BigDecimal end) {
        return end.divide(start, MathContext.DECIMAL64).subtract(BigDecimal.ONE);
    }

    /** A fraction as a percentage with two decimals: -0.627 is -62.70. */
    private static Json percent(BigDecimal fraction) {
        return new JsonNumber(fraction.movePointRight(2).setScale(2, RoundingMode.HALF_EVEN));
    }
}

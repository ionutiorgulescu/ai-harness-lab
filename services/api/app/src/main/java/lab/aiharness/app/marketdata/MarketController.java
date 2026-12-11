package lab.aiharness.app.marketdata;

import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /market/prices}: a ticker's daily closes over a period, for the console's charts. The
 * console asks for the periods the agent's own tool calls used, so a chart shows the data behind
 * the answer. Read-only, from the snapshot.
 */
@RestController
class MarketController {

    private final MarketQueries queries;

    MarketController(MarketQueries queries) {
        this.queries = queries;
    }

    /**
     * The query, checked like a NestJS query DTO: a 400 problem response before the endpoint runs
     * if a field is missing, malformed, or the period is backwards or longer than ten years.
     */
    record PriceQuery(
            @NotNull @Pattern(regexp = "[A-Z0-9.^=-]{1,15}", message = "must be a ticker, e.g. KO") String symbol,

            @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate from,

            @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
            LocalDate to) {

        @AssertTrue(message = "must start on or before 'to', and span at most ten years") boolean isPeriod() {
            return from == null
                    || to == null
                    || (!from.isAfter(to) && !from.plusYears(10).isBefore(to));
        }
    }

    /** One trading day: the close, and the close adjusted for splits and dividends. */
    record Point(LocalDate date, BigDecimal close, BigDecimal adjClose) {}

    record PriceSeries(String symbol, List<Point> prices) {}

    /** 200 with the days in the period, oldest first (none if it has no trading days); 404 for an unknown ticker. */
    @GetMapping("/market/prices")
    PriceSeries prices(@Valid PriceQuery query) {
        return Optional.of(query.symbol())
                .filter(queries::exists)
                .map(symbol -> new PriceSeries(
                        symbol,
                        queries.prices(symbol, query.from(), query.to()).stream()
                                .map(bar -> new Point(bar.date(), bar.close(), bar.adjClose()))
                                .toList()))
                .orElseThrow(() -> new ErrorResponseException(
                        HttpStatus.NOT_FOUND,
                        ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No ticker " + query.symbol()),
                        null));
    }
}

package lab.aiharness.app.paper;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code GET /portfolio}'s body. Amounts are rounded to cents for reading; the account keeps
 * every digit.
 */
record PortfolioResponse(
        BigDecimal startingCash,
        BigDecimal cash,
        BigDecimal positionsValue,
        BigDecimal totalValue,
        BigDecimal profitLoss,
        List<PositionView> positions,
        List<WatchView> watchlist) {

    /** A position; with no price in the data now, its price, value and profit are left out. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PositionView(
            String symbol,
            int shares,
            BigDecimal averageCost,
            @Nullable BigDecimal price,
            @Nullable BigDecimal value,
            @Nullable BigDecimal profitLoss) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record WatchView(
            String symbol,
            String reason,
            Instant addedAt,
            @Nullable String runId) {}

    static PortfolioResponse of(Portfolio p) {
        return new PortfolioResponse(
                cents(p.startingCash()),
                cents(p.cash()),
                cents(p.positionsValue()),
                cents(p.totalValue()),
                cents(p.profitLoss()),
                p.positions().stream()
                        .map(position -> new PositionView(
                                position.symbol(),
                                position.shares(),
                                cents(position.averageCost()),
                                centsOrNull(position.price()),
                                centsOrNull(position.value()),
                                centsOrNull(position.profitLoss())))
                        .toList(),
                p.watchlist().stream()
                        .map(entry -> new WatchView(entry.symbol(), entry.reason(), entry.addedAt(), entry.runId()))
                        .toList());
    }

    static BigDecimal cents(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_EVEN);
    }

    private static @Nullable BigDecimal centsOrNull(@Nullable BigDecimal amount) {
        return amount == null ? null : cents(amount);
    }
}

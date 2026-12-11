package lab.aiharness.app.paper;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * The paper account as it stands: cash, what it holds, and the watchlist. Values use the
 * snapshot's latest prices.
 *
 * @param startingCash what the account opened with
 * @param cash what is left to buy with
 */
public record Portfolio(
        BigDecimal startingCash, BigDecimal cash, List<Position> positions, List<WatchlistEntry> watchlist) {

    public Portfolio {
        positions = List.copyOf(positions);
        watchlist = List.copyOf(watchlist);
    }

    /** What the positions are worth; a position with no price counts at what it cost. */
    public BigDecimal positionsValue() {
        return positions.stream().map(Position::valueOrCost).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public BigDecimal totalValue() {
        return cash.add(positionsValue());
    }

    /** Gained or lost since the account opened, sales included. */
    public BigDecimal profitLoss() {
        return totalValue().subtract(startingCash);
    }

    /**
     * Shares held in one ticker.
     *
     * @param averageCost what each share held cost, on average; a sale doesn't change it
     * @param price the snapshot's latest price, or null if the data has none now
     */
    public record Position(
            String symbol,
            int shares,
            BigDecimal averageCost,
            @Nullable BigDecimal price) {

        public BigDecimal cost() {
            return averageCost.multiply(BigDecimal.valueOf(shares));
        }

        public @Nullable BigDecimal value() {
            return price == null ? null : price.multiply(BigDecimal.valueOf(shares));
        }

        /** Not yet realised: what the shares are worth now, less what they cost. */
        public @Nullable BigDecimal profitLoss() {
            BigDecimal value = value();
            return value == null ? null : value.subtract(cost());
        }

        BigDecimal valueOrCost() {
            BigDecimal value = value();
            return value == null ? cost() : value;
        }
    }

    /** A ticker to keep an eye on; {@code runId} is the run that added it (or last changed why). */
    public record WatchlistEntry(
            String symbol,
            String reason,
            Instant addedAt,
            @Nullable String runId) {}
}

package lab.aiharness.app.paper;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lab.aiharness.app.paper.Portfolio.Position;
import lab.aiharness.app.paper.Portfolio.WatchlistEntry;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The paper account: places orders, keeps the watchlist, and works out the portfolio. Every rule
 * of paper trading lives here, so the tools and the HTTP API only translate.
 *
 * <p>Orders fill at once, whole shares only, at the snapshot's latest price: no fees, no
 * slippage. Long only: a sale can't be bigger than what is held, and a buy can't cost more than
 * the cash left.
 *
 * <p>Changes take an idempotency key, the tool call's: a call run again after a crash finds its
 * order and places nothing new. Each order locks the account's row first, like TypeORM's
 * {@code pessimistic_write}, so two runs at once can't both spend the same cash.
 */
@Component
public class PaperAccount {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    PaperAccount(JdbcClient jdbc, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    /**
     * A filled order.
     *
     * @param runId the run whose call placed it, read from its idempotency key; null for a key
     *     made outside a run (in a test, say)
     */
    public record Order(
            long id,
            String symbol,
            Side side,
            int quantity,
            BigDecimal price,
            Instant placedAt,
            @Nullable String runId) {

        public BigDecimal total() {
            return price.multiply(BigDecimal.valueOf(quantity));
        }
    }

    /**
     * What placing an order did.
     *
     * @param alreadyPlaced the key's order existed: an earlier try of the same call placed it
     * @param cash the cash left now
     * @param sharesHeld shares of the order's ticker held now
     */
    public record Placed(Order order, boolean alreadyPlaced, BigDecimal cash, int sharesHeld) {}

    /** What adding to the watchlist did; {@code added} is false if the ticker was there already. */
    public record Watched(WatchlistEntry entry, boolean added) {}

    /**
     * Buys or sells {@code quantity} shares of {@code symbol} at the snapshot's latest price.
     *
     * @throws OrderRefusedException if the ticker is unknown or has no price, or the account
     *     can't cover the order
     */
    public Placed place(String idempotencyKey, String symbol, Side side, int quantity) {
        if (quantity < 1) {
            throw new OrderRefusedException("The quantity must be at least 1 share.");
        }
        return Objects.requireNonNull(transaction.execute(status -> {
            BigDecimal startingCash = jdbc.sql("select starting_cash from paper_account where id = 1 for update")
                    .query(BigDecimal.class)
                    .single();
            Optional<Order> earlier = order(idempotencyKey);
            if (earlier.isPresent()) {
                Order order = earlier.get();
                return new Placed(order, true, cash(startingCash), sharesHeld(order.symbol()));
            }
            BigDecimal price = price(symbol);
            int held = sharesHeld(symbol);
            BigDecimal cash = cash(startingCash);
            BigDecimal total = price.multiply(BigDecimal.valueOf(quantity));
            if (side == Side.BUY && total.compareTo(cash) > 0) {
                throw new OrderRefusedException("Not enough cash: %d %s at %s costs %s, and the account has %s."
                        .formatted(quantity, symbol, money(price), money(total), money(cash)));
            }
            if (side == Side.SELL && quantity > held) {
                throw new OrderRefusedException(
                        "The account holds %d %s, so it can't sell %d. Paper trading is long only: no short sales."
                                .formatted(held, symbol, quantity));
            }
            Order order = jdbc.sql("""
                            insert into paper_orders (idempotency_key, symbol, side, quantity, price)
                            values (:key, :symbol, :side, :quantity, :price)
                            returning id, symbol, side, quantity, price, placed_at, idempotency_key
                            """)
                    .param("key", idempotencyKey)
                    .param("symbol", symbol)
                    .param("side", side.wire())
                    .param("quantity", quantity)
                    .param("price", price)
                    .query(PaperAccount::order)
                    .single();
            BigDecimal cashAfter = side == Side.BUY ? cash.subtract(total) : cash.add(total);
            return new Placed(order, false, cashAfter, side == Side.BUY ? held + quantity : held - quantity);
        }));
    }

    /**
     * Puts {@code symbol} on the watchlist with a reason; if it is there already, the reason is
     * replaced. Doing it again with the same key changes nothing.
     *
     * @throws OrderRefusedException if the ticker is unknown
     */
    public Watched watch(String idempotencyKey, String symbol, String reason) {
        if (!exists(symbol)) {
            throw unknown(symbol);
        }
        return jdbc.sql("""
                        insert into watchlist (symbol, reason, added_by) values (:symbol, :reason, :key)
                        on conflict (symbol) do update set reason = excluded.reason, added_by = excluded.added_by
                        returning symbol, reason, added_at, added_by, (xmax = 0) as inserted
                        """) // xmax is 0 for a row this statement inserted, not one it updated
                .param("symbol", symbol)
                .param("reason", reason)
                .param("key", idempotencyKey)
                .query((rs, row) -> new Watched(entry(rs, row), rs.getBoolean("inserted")))
                .single();
    }

    /** The account as it stands now. */
    public Portfolio portfolio() {
        return Objects.requireNonNull(transaction.execute(status -> {
            BigDecimal startingCash = jdbc.sql("select starting_cash from paper_account where id = 1")
                    .query(BigDecimal.class)
                    .single();
            return new Portfolio(startingCash, cash(startingCash), positions(), watchlist());
        }));
    }

    private Optional<Order> order(String idempotencyKey) {
        return jdbc.sql("""
                        select id, symbol, side, quantity, price, placed_at, idempotency_key
                        from paper_orders where idempotency_key = :key
                        """)
                .param("key", idempotencyKey)
                .query(PaperAccount::order)
                .optional();
    }

    private static Order order(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Order(
                rs.getLong("id"),
                rs.getString("symbol"),
                Side.of(rs.getString("side")),
                rs.getInt("quantity"),
                rs.getBigDecimal("price"),
                rs.getObject("placed_at", OffsetDateTime.class).toInstant(),
                runOf(rs.getString("idempotency_key")));
    }

    /**
     * The run a change came from. A call's idempotency key is {@code <run id>:<call id>}
     * (core's {@code RunRequest}), so the account needs no column of its own to know it.
     */
    static @Nullable String runOf(@Nullable String idempotencyKey) {
        if (idempotencyKey == null) {
            return null;
        }
        String head = idempotencyKey.substring(0, Math.max(idempotencyKey.indexOf(':'), 0));
        try {
            return java.util.UUID.fromString(head).toString();
        } catch (IllegalArgumentException e) {
            return null; // no run id in front: a key made outside a run
        }
    }

    /** The latest orders, newest first: the account's history, each with the run that placed it. */
    public List<Order> orders(int limit) {
        return jdbc.sql("""
                        select id, symbol, side, quantity, price, placed_at, idempotency_key
                        from paper_orders order by id desc limit :limit
                        """).param("limit", limit).query(PaperAccount::order).list();
    }

    private BigDecimal cash(BigDecimal startingCash) {
        BigDecimal spent = jdbc.sql("""
                        select coalesce(sum(case side when 'buy' then quantity * price else -quantity * price end), 0)
                        from paper_orders
                        """).query(BigDecimal.class).single();
        return startingCash.subtract(spent);
    }

    private int sharesHeld(String symbol) {
        return jdbc.sql("""
                        select coalesce(sum(case side when 'buy' then quantity else -quantity end), 0)::int
                        from paper_orders where symbol = :symbol
                        """).param("symbol", symbol).query(Integer.class).single();
    }

    /** The snapshot's latest price; refused if the ticker is unknown or has none. */
    private BigDecimal price(String symbol) {
        List<Optional<BigDecimal>> prices = jdbc.sql("select price from securities where symbol = :symbol")
                .param("symbol", symbol)
                .query((rs, row) -> Optional.ofNullable(rs.getBigDecimal("price")))
                .list();
        if (prices.isEmpty()) {
            throw unknown(symbol);
        }
        return prices.getFirst()
                .filter(price -> price.signum() > 0)
                .orElseThrow(() -> new OrderRefusedException("The data has no price for " + symbol + " to trade at."));
    }

    private boolean exists(String symbol) {
        return jdbc.sql("select exists (select 1 from securities where symbol = :symbol)")
                .param("symbol", symbol)
                .query(Boolean.class)
                .single();
    }

    private static OrderRefusedException unknown(String symbol) {
        return new OrderRefusedException(
                "Unknown ticker '" + symbol + "'. Call list_tickers for the symbols available.");
    }

    /**
     * Each ticker held, worked out by replaying its orders: a buy adds shares at its price, a sale
     * takes shares out at the average cost, so the average cost doesn't change on a sale.
     */
    private List<Position> positions() {
        record Row(String symbol, Side side, int quantity, BigDecimal price) {}
        List<Row> rows = jdbc.sql("select symbol, side, quantity, price from paper_orders order by symbol, id")
                .query((rs, row) -> new Row(
                        rs.getString("symbol"),
                        Side.of(rs.getString("side")),
                        rs.getInt("quantity"),
                        rs.getBigDecimal("price")))
                .list();
        Map<String, Holding> holdings = new LinkedHashMap<>();
        for (Row r : rows) {
            Holding holding = holdings.computeIfAbsent(r.symbol(), s -> new Holding());
            if (r.side() == Side.BUY) {
                holding.cost = holding.cost.add(r.price().multiply(BigDecimal.valueOf(r.quantity())));
            } else {
                holding.cost = holding.cost.subtract(holding.averageCost().multiply(BigDecimal.valueOf(r.quantity())));
            }
            holding.shares += r.side() == Side.BUY ? r.quantity() : -r.quantity();
            if (holding.shares == 0) {
                holding.cost = BigDecimal.ZERO; // sold out: no rounding dust carried into a later buy
            }
        }
        List<Position> positions = new ArrayList<>();
        holdings.forEach((symbol, holding) -> {
            if (holding.shares > 0) {
                positions.add(new Position(symbol, holding.shares, holding.averageCost(), latestPrice(symbol)));
            }
        });
        return positions;
    }

    /** Shares of one ticker and what they cost, while replaying its orders. */
    private static final class Holding {
        int shares;
        BigDecimal cost = BigDecimal.ZERO;

        BigDecimal averageCost() {
            return shares == 0 ? BigDecimal.ZERO : cost.divide(BigDecimal.valueOf(shares), MathContext.DECIMAL64);
        }
    }

    private @Nullable BigDecimal latestPrice(String symbol) {
        return jdbc.sql("select price from securities where symbol = :symbol")
                .param("symbol", symbol)
                .query((rs, row) -> Optional.ofNullable(rs.getBigDecimal("price")))
                .optional()
                .flatMap(price -> price)
                .orElse(null);
    }

    private List<WatchlistEntry> watchlist() {
        return jdbc.sql("select symbol, reason, added_at, added_by from watchlist order by added_at, symbol")
                .query(PaperAccount::entry)
                .list();
    }

    private static WatchlistEntry entry(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new WatchlistEntry(
                rs.getString("symbol"),
                rs.getString("reason"),
                rs.getObject("added_at", OffsetDateTime.class).toInstant(),
                runOf(rs.getString("added_by")));
    }

    /** An amount for reading, like a quote: two decimals. */
    public static String money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_EVEN).toPlainString();
    }
}

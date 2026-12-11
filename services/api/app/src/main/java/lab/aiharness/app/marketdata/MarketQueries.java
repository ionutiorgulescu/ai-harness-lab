package lab.aiharness.app.marketdata;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads market data for the agent's tools. Read-only: nothing here writes. */
@Repository
public class MarketQueries {

    private final JdbcClient jdbc;

    MarketQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public record Ticker(
            String symbol,
            String name,
            String quoteType,
            @Nullable String sector) {}

    public record Profile(
            String symbol,
            String name,
            String quoteType,
            @Nullable String exchange,
            @Nullable String currency,
            @Nullable String sector,
            @Nullable String industry,
            @Nullable String country,
            @Nullable Long employees,
            @Nullable String website,
            @Nullable String summary) {}

    public record Quote(
            @Nullable BigDecimal price,
            @Nullable BigDecimal previousClose,
            @Nullable String currency,
            @Nullable OffsetDateTime marketTime) {}

    public record Bar(
            LocalDate date,
            BigDecimal open,
            BigDecimal high,
            BigDecimal low,
            BigDecimal close,
            BigDecimal adjClose,
            long volume) {}

    public record Coverage(LocalDate first, LocalDate last) {}

    /** What the whole data set covers, and when the snapshot was taken. */
    public record DataCoverage(LocalDate first, LocalDate last, OffsetDateTime fetchedAt) {}

    public record Article(
            String id, String title, String publisher, OffsetDateTime publishedAt, String link, List<String> related) {}

    public List<Ticker> tickers() {
        return jdbc.sql("select symbol, name, quote_type, sector from securities order by symbol")
                .query((rs, row) -> new Ticker(
                        rs.getString("symbol"),
                        rs.getString("name"),
                        rs.getString("quote_type"),
                        rs.getString("sector")))
                .list();
    }

    public boolean exists(String symbol) {
        return jdbc.sql("select exists (select 1 from securities where symbol = :symbol)")
                .param("symbol", symbol)
                .query(Boolean.class)
                .single();
    }

    public Optional<Profile> profile(String symbol) {
        return jdbc.sql("""
                        select symbol, name, quote_type, exchange, currency, sector, industry, country,
                               employees, website, summary
                        from securities where symbol = :symbol
                        """)
                .param("symbol", symbol)
                .query((rs, row) -> new Profile(
                        rs.getString("symbol"),
                        rs.getString("name"),
                        rs.getString("quote_type"),
                        rs.getString("exchange"),
                        rs.getString("currency"),
                        rs.getString("sector"),
                        rs.getString("industry"),
                        rs.getString("country"),
                        rs.getObject("employees", Long.class),
                        rs.getString("website"),
                        rs.getString("summary")))
                .optional();
    }

    public Optional<Quote> quote(String symbol) {
        return jdbc.sql("select price, previous_close, currency, market_time from securities where symbol = :symbol")
                .param("symbol", symbol)
                .query((rs, row) -> new Quote(
                        rs.getBigDecimal("price"),
                        rs.getBigDecimal("previous_close"),
                        rs.getString("currency"),
                        rs.getObject("market_time", OffsetDateTime.class)))
                .optional();
    }

    /** The key statistics as JSON text, as stored. */
    public Optional<String> keyStats(String symbol) {
        return jdbc.sql("select key_stats::text from securities where symbol = :symbol")
                .param("symbol", symbol)
                .query(String.class)
                .optional();
    }

    /** Daily bars from {@code from} to {@code to}, both included, oldest first. */
    public List<Bar> prices(String symbol, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                        select date, open, high, low, close, adj_close, volume from daily_prices
                        where symbol = :symbol and date between :from and :to order by date
                        """)
                .param("symbol", symbol)
                .param("from", from)
                .param("to", to)
                .query(MarketQueries::bar)
                .list();
    }

    /** The last trading day before {@code date}: where a return over a period starts. */
    public Optional<Bar> lastBarBefore(String symbol, LocalDate date) {
        return jdbc.sql("""
                        select date, open, high, low, close, adj_close, volume from daily_prices
                        where symbol = :symbol and date < :date order by date desc limit 1
                        """)
                .param("symbol", symbol)
                .param("date", date)
                .query(MarketQueries::bar)
                .optional();
    }

    public Optional<Coverage> priceCoverage(String symbol) {
        // No prices: "having" leaves no row at all, so the result is empty instead of two nulls.
        return jdbc.sql("""
                        select min(date) as first, max(date) as last from daily_prices
                        where symbol = :symbol having count(*) > 0
                        """)
                .param("symbol", symbol)
                .query((rs, row) ->
                        new Coverage(rs.getObject("first", LocalDate.class), rs.getObject("last", LocalDate.class)))
                .optional();
    }

    /** Empty until something is imported. */
    public Optional<DataCoverage> dataCoverage() {
        return jdbc.sql("""
                        select min(p.date) as first, max(p.date) as last,
                               (select max(fetched_at) from securities) as fetched_at
                        from daily_prices p having count(*) > 0
                        """)
                .query((rs, row) -> new DataCoverage(
                        rs.getObject("first", LocalDate.class),
                        rs.getObject("last", LocalDate.class),
                        rs.getObject("fetched_at", OffsetDateTime.class)))
                .optional();
    }

    /**
     * Statements of one period type, newest first, as column name to value. Only the amount
     * columns can be null.
     */
    public List<Map<String, @Nullable Object>> statements(String symbol, String periodType) {
        return jdbc.sql("""
                        select * from financial_statements
                        where symbol = :symbol and period_type = :periodType order by period_end desc
                        """)
                .param("symbol", symbol)
                .param("periodType", periodType)
                .query()
                .listOfRows();
    }

    public List<Article> news(String symbol, int limit) {
        return jdbc.sql("""
                        select id, title, publisher, published_at, link, related_tickers from news
                        where symbol = :symbol order by published_at desc, id limit :limit
                        """)
                .param("symbol", symbol)
                .param("limit", limit)
                .query(MarketQueries::article)
                .list();
    }

    private static Article article(ResultSet rs, int row) throws SQLException {
        return new Article(
                rs.getString("id"),
                rs.getString("title"),
                rs.getString("publisher"),
                rs.getObject("published_at", OffsetDateTime.class),
                rs.getString("link"),
                List.of((String[]) rs.getArray("related_tickers").getArray()));
    }

    /** One article of a ticker's news, by its id. */
    public Optional<Article> article(String symbol, String id) {
        return jdbc.sql("""
                        select id, title, publisher, published_at, link, related_tickers from news
                        where symbol = :symbol and id = :id
                        """)
                .param("symbol", symbol)
                .param("id", id)
                .query(MarketQueries::article)
                .optional();
    }

    private static Bar bar(ResultSet rs, int row) throws SQLException {
        return new Bar(
                rs.getObject("date", LocalDate.class),
                rs.getBigDecimal("open"),
                rs.getBigDecimal("high"),
                rs.getBigDecimal("low"),
                rs.getBigDecimal("close"),
                rs.getBigDecimal("adj_close"),
                rs.getLong("volume"));
    }
}

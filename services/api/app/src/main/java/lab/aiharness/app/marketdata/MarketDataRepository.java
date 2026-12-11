package lab.aiharness.app.marketdata;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Writes market data. Plain SQL (ADR 0009): what runs is what you read here. */
@Repository
class MarketDataRepository {

    private final JdbcClient jdbc;
    private final JdbcTemplate batch; // JdbcClient has no batch insert; thousands of price rows need one

    MarketDataRepository(JdbcClient jdbc, JdbcTemplate batch) {
        this.jdbc = jdbc;
        this.batch = batch;
    }

    /**
     * Stores a fresh snapshot of the ticker, in one transaction: readers see old or new. Prices,
     * dividends, splits and statements are replaced (Yahoo revises adjusted closes after every
     * dividend). News is added to, never cut: a past run's sources keep their articles.
     */
    @Transactional
    void replace(TickerSnapshot s) {
        for (String table : List.of("daily_prices", "dividends", "splits", "financial_statements")) {
            jdbc.sql("delete from " + table + " where symbol = :symbol") // fixed names, not input
                    .param("symbol", s.symbol())
                    .update();
        }

        var p = s.profile();
        jdbc.sql("""
                        insert into securities (symbol, name, quote_type, exchange, currency, sector, industry,
                            country, employees, website, summary, price, previous_close, market_time, key_stats,
                            fetched_at, source)
                        values (:symbol, :name, :quoteType, :exchange, :currency, :sector, :industry,
                            :country, :employees, :website, :summary, :price, :previousClose, :marketTime,
                            cast(:keyStats as jsonb), :fetchedAt, :source)
                        on conflict (symbol) do update set name = excluded.name, quote_type = excluded.quote_type,
                            exchange = excluded.exchange, currency = excluded.currency, sector = excluded.sector,
                            industry = excluded.industry, country = excluded.country,
                            employees = excluded.employees, website = excluded.website,
                            summary = excluded.summary, price = excluded.price,
                            previous_close = excluded.previous_close, market_time = excluded.market_time,
                            key_stats = excluded.key_stats, fetched_at = excluded.fetched_at,
                            source = excluded.source
                        """)
                .param("symbol", s.symbol())
                .param("name", p.name())
                .param("quoteType", p.quoteType())
                .param("exchange", p.exchange())
                .param("currency", p.currency())
                .param("sector", p.sector())
                .param("industry", p.industry())
                .param("country", p.country())
                .param("employees", p.employees())
                .param("website", p.website())
                .param("summary", p.summary())
                .param("price", s.quote().price())
                .param("previousClose", s.quote().previousClose())
                .param("marketTime", timestamp(s.quote().marketTime()))
                .param("keyStats", s.keyStats().toString())
                .param("fetchedAt", timestamp(s.fetchedAt()))
                .param("source", s.source().library() + "@" + s.source().version())
                .update();

        insert(
                "insert into daily_prices (symbol, date, open, high, low, close, adj_close, volume)"
                        + " values (?, ?, ?, ?, ?, ?, ?, ?)",
                s.prices().bars(),
                b -> new Object[] {
                    s.symbol(), date(b.date()), b.open(), b.high(), b.low(), b.close(), b.adjClose(), b.volume()
                });
        insert("insert into dividends (symbol, date, amount) values (?, ?, ?)", s.dividends(), d ->
                new Object[] {s.symbol(), date(d.date()), d.amount()});
        insert("insert into splits (symbol, date, numerator, denominator) values (?, ?, ?, ?)", s.splits(), x ->
                new Object[] {s.symbol(), date(x.date()), x.numerator(), x.denominator()});
        String statements = "insert into financial_statements (symbol, period_type, period_end, total_revenue,"
                + " cost_of_revenue, gross_profit, research_and_development, operating_income, ebitda, net_income,"
                + " diluted_eps, diluted_average_shares, total_assets, total_liabilities, stockholders_equity,"
                + " total_debt, cash_and_equivalents, operating_cash_flow, capital_expenditure, free_cash_flow,"
                + " dividends_paid, share_repurchases)"
                + " values (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        insert(statements, s.financials().annual(), f -> statement(s.symbol(), f));
        insert(statements, s.financials().quarterly(), f -> statement(s.symbol(), f));
        insert(
                "insert into news (symbol, id, title, publisher, published_at, link, related_tickers)"
                        + " values (?, ?, ?, ?, ?, ?, ?)"
                        + " on conflict (symbol, id) do update set title = excluded.title,"
                        + " publisher = excluded.publisher, published_at = excluded.published_at,"
                        + " link = excluded.link, related_tickers = excluded.related_tickers",
                s.news(),
                n -> new Object[] {
                    s.symbol(),
                    n.id(),
                    n.title(),
                    n.publisher(),
                    timestamp(n.publishedAt()),
                    n.link(),
                    n.relatedTickers().toArray(String[]::new)
                });
    }

    private <T> void insert(String sql, List<T> rows, Function<T, @Nullable Object[]> values) {
        if (!rows.isEmpty()) {
            batch.batchUpdate(sql, rows.stream().map(values).toList());
        }
    }

    private static @Nullable Object[] statement(String symbol, TickerSnapshot.Statement f) {
        return new @Nullable Object[] {
            symbol,
            f.periodType(),
            date(f.periodEnd()),
            f.totalRevenue(),
            f.costOfRevenue(),
            f.grossProfit(),
            f.researchAndDevelopment(),
            f.operatingIncome(),
            f.ebitda(),
            f.netIncome(),
            f.dilutedEps(),
            f.dilutedAverageShares(),
            f.totalAssets(),
            f.totalLiabilities(),
            f.stockholdersEquity(),
            f.totalDebt(),
            f.cashAndEquivalents(),
            f.operatingCashFlow(),
            f.capitalExpenditure(),
            f.freeCashFlow(),
            f.dividendsPaid(),
            f.shareRepurchases()
        };
    }

    private static Date date(LocalDate date) {
        return Date.valueOf(date);
    }

    private static @Nullable Timestamp timestamp(@Nullable Instant instant) {
        return instant == null ? null : Timestamp.from(instant);
    }
}

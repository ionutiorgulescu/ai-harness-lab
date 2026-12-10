package lab.aiharness.app.marketdata;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * One snapshot file, as {@code contracts/market-snapshot.schema.json} ({@code TickerSnapshot})
 * describes it. Read only after the file passed the schema, so every required field is there.
 * Amounts are {@link BigDecimal}: the exact digits from the file, no float rounding.
 */
record TickerSnapshot(
        String symbol,
        Instant fetchedAt,
        Source source,
        Profile profile,
        JsonNode keyStats,
        Quote quote,
        Prices prices,
        List<Dividend> dividends,
        List<Split> splits,
        Financials financials,
        List<NewsItem> news) {

    record Source(String library, String version) {}

    record Profile(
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

    record Quote(
            @Nullable BigDecimal price,
            @Nullable BigDecimal previousClose,
            @Nullable Instant marketTime) {}

    record Prices(String interval, List<Bar> bars) {}

    record Bar(
            LocalDate date,
            BigDecimal open,
            BigDecimal high,
            BigDecimal low,
            BigDecimal close,
            BigDecimal adjClose,
            long volume) {}

    record Dividend(LocalDate date, BigDecimal amount) {}

    record Split(LocalDate date, BigDecimal numerator, BigDecimal denominator) {}

    record Financials(List<Statement> annual, List<Statement> quarterly) {}

    /** One reporting period: income statement, balance sheet and cash flow together. */
    record Statement(
            LocalDate periodEnd,
            String periodType,
            @Nullable BigDecimal totalRevenue,
            @Nullable BigDecimal costOfRevenue,
            @Nullable BigDecimal grossProfit,
            @Nullable BigDecimal researchAndDevelopment,
            @Nullable BigDecimal operatingIncome,
            @Nullable BigDecimal ebitda,
            @Nullable BigDecimal netIncome,
            @Nullable BigDecimal dilutedEps,
            @Nullable BigDecimal dilutedAverageShares,
            @Nullable BigDecimal totalAssets,
            @Nullable BigDecimal totalLiabilities,
            @Nullable BigDecimal stockholdersEquity,
            @Nullable BigDecimal totalDebt,
            @Nullable BigDecimal cashAndEquivalents,
            @Nullable BigDecimal operatingCashFlow,
            @Nullable BigDecimal capitalExpenditure,
            @Nullable BigDecimal freeCashFlow,
            @Nullable BigDecimal dividendsPaid,
            @Nullable BigDecimal shareRepurchases) {}

    record NewsItem(
            String id, String title, String publisher, Instant publishedAt, String link, List<String> relatedTickers) {}
}

package lab.aiharness.app.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.marketdata.Headlines;
import lab.aiharness.app.marketdata.MarketDataImporter;
import lab.aiharness.core.tool.Tool;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.Toolbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The tools over real Postgres, loaded with the synthetic ACME snapshot: weekday bars from
 * 2022-12-30 to 2023-12-29, set so the numbers below can be checked by hand.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class MarketToolsTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    // Decimals stay as written (100.00, not 100.0), so the assertions see the model's text.
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Autowired
    Toolbox tools;

    @Autowired
    MarketDataImporter importer;

    @TempDir
    Path folder;

    @BeforeEach
    void load_acme_and_an_etf() throws IOException {
        ObjectNode acme;
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            acme = (ObjectNode) JSON.readTree(in);
        }
        Files.writeString(folder.resolve("ACME.json"), acme.toString());
        // An ETF: no financial statements.
        ObjectNode etf = acme.deepCopy();
        etf.put("symbol", "ETFX");
        ((ObjectNode) etf.get("profile")).put("quoteType", "ETF").put("name", "Test ETF");
        ((ObjectNode) etf.get("financials")).putArray("annual");
        ((ObjectNode) etf.get("financials")).putArray("quarterly");
        Files.writeString(folder.resolve("ETFX.json"), etf.toString());
        assertThat(importer.importFolder(folder).rejected()).isEmpty();
    }

    @Test
    void the_toolbox_offers_the_market_tools_then_run_python_then_the_paper_account() {
        assertThat(tools.specs().stream().map(spec -> spec.name()))
                .containsExactly(
                        "list_tickers",
                        "get_profile",
                        "get_quote",
                        "get_key_stats",
                        "get_prices",
                        "get_risk_stats",
                        "get_financials",
                        "get_news",
                        "run_python",
                        "get_portfolio",
                        "add_to_watchlist",
                        "place_paper_order");
    }

    @Nested
    class GetPrices {

        @Test
        void a_full_year_measures_from_the_close_before_it() {
            JsonNode out = success("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\",\"to\":\"2023-12-31\"}");
            JsonNode summary = out.get("summary");

            assertThat(summary.get("start").toString())
                    .isEqualTo("{\"date\":\"2022-12-30\",\"close\":100.00,\"adjClose\":98.00}");
            assertThat(summary.get("end").get("date").asString()).isEqualTo("2023-12-29");
            assertThat(summary.get("priceChangePct").toString()).isEqualTo("25.00"); // 125 / 100
            assertThat(summary.get("totalReturnPct").toString()).isEqualTo("27.50"); // 124.95 / 98
            assertThat(summary.get("high").toString()).isEqualTo("{\"date\":\"2023-06-30\",\"price\":150.00}");
            assertThat(summary.get("low").toString()).isEqualTo("{\"date\":\"2023-03-15\",\"price\":80.00}");
            assertThat(summary.get("tradingDays").asInt()).isEqualTo(260);
        }

        @Test
        void a_year_comes_as_one_bar_per_week() {
            JsonNode out = success("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\",\"to\":\"2023-12-31\"}");

            assertThat(out.get("interval").asString()).isEqualTo("1wk");
            assertThat(dates(out)).hasSize(52).startsWith("2023-01-06").endsWith("2023-12-29"); // Fridays
            assertThat(out.get("bars").get(0).has("open")).isFalse(); // close, adjClose, volume only
        }

        @Test
        void a_month_comes_as_daily_bars() {
            JsonNode out = success("get_prices", "{\"symbol\":\"acme\",\"from\":\"2023-01-01\",\"to\":\"2023-01-31\"}");

            assertThat(out.get("symbol").asString()).isEqualTo("ACME"); // lower case is fine
            assertThat(out.get("interval").asString()).isEqualTo("1d");
            assertThat(dates(out)).hasSize(22).startsWith("2023-01-02");
            assertThat(out.get("bars").get(1).toString())
                    .isEqualTo("{\"date\":\"2023-01-03\",\"open\":100.10,\"high\":100.60,\"low\":99.60,"
                            + "\"close\":100.10,\"adjClose\":98.12,\"volume\":1002}");
        }

        @Test
        void years_come_as_monthly_bars_from_where_the_data_starts() {
            JsonNode out = success("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2020-01-01\",\"to\":\"2023-12-31\"}");

            assertThat(out.get("interval").asString()).isEqualTo("1mo");
            assertThat(dates(out)).hasSize(13).startsWith("2022-12-30", "2023-01-31");
            assertThat(out.get("summary").get("start").get("date").asString()).isEqualTo("2022-12-30");
        }

        @Test
        void mistakes_come_back_as_failures_the_model_can_fix() {
            assertThat(failure("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2010-01-01\",\"to\":\"2010-12-31\"}"))
                    .isEqualTo("No prices for ACME between 2010-01-01 and 2010-12-31."
                            + " The data covers 2022-12-30 to 2023-12-29.");
            assertThat(failure("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2023-12-31\",\"to\":\"2023-01-01\"}"))
                    .isEqualTo("'from' (2023-12-31) is after 'to' (2023-01-01).");
            assertThat(failure("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2023-02-30\",\"to\":\"2023-03-31\"}"))
                    .isEqualTo("'from' must be a date like 2023-01-31, not '2023-02-30'.");
            assertThat(failure("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\"}"))
                    .isEqualTo("'to' is required.");
            assertThat(failure("get_prices", "{\"symbol\":\"ACME\"}")).startsWith("Give a 'period'");
        }

        @Test
        void a_named_period_measures_the_same_as_its_dates() {
            JsonNode dated =
                    success("get_prices", "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\",\"to\":\"2023-12-31\"}");
            JsonNode named = success("get_prices", "{\"symbol\":\"ACME\",\"period\":\"2023\"}");

            assertThat(named.get("from").asString()).isEqualTo("2023-01-01");
            assertThat(named.get("to").asString()).isEqualTo("2023-12-31");
            assertThat(named.get("period").asString()).isEqualTo("2023");
            assertThat(named.get("summary")).isEqualTo(dated.get("summary"));
            assertThat(success("get_risk_stats", "{\"symbol\":\"ACME\",\"period\":\"2023\"}")
                            .get("maxDrawdown"))
                    .isEqualTo(success(
                                    "get_risk_stats",
                                    "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\",\"to\":\"2023-12-31\"}")
                            .get("maxDrawdown"));
        }
    }

    /** Expected values computed separately, in Python, from the ACME snapshot. */
    @Nested
    class GetRiskStats {

        @Test
        void a_year_has_its_drawdown_volatility_and_extreme_days() {
            JsonNode out =
                    success("get_risk_stats", "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\",\"to\":\"2023-12-31\"}");

            assertThat(out.get("start").asString()).isEqualTo("2022-12-30"); // the close before, like get_prices
            assertThat(out.get("maxDrawdown").toString())
                    .isEqualTo("{\"pct\":-1.93,\"peak\":{\"date\":\"2023-01-02\",\"adjClose\":100.05},"
                            + "\"trough\":{\"date\":\"2023-01-03\",\"adjClose\":98.12},"
                            + "\"recoveredOn\":\"2023-01-04\"}");
            assertThat(out.get("volatilityPct").toString()).isEqualTo("10.96");
            assertThat(out.get("bestDay").toString()).isEqualTo("{\"date\":\"2023-12-29\",\"returnPct\":10.62}");
            assertThat(out.get("worstDay").toString()).isEqualTo("{\"date\":\"2023-01-03\",\"returnPct\":-1.93}");
            assertThat(out.get("tradingDays").asInt()).isEqualTo(260);
        }

        @Test
        void a_shorter_period_has_its_own_volatility() {
            JsonNode out =
                    success("get_risk_stats", "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\",\"to\":\"2023-03-31\"}");

            assertThat(out.get("volatilityPct").toString()).isEqualTo("6.89");
            assertThat(out.get("bestDay").toString()).isEqualTo("{\"date\":\"2023-01-02\",\"returnPct\":2.09}");
        }

        @Test
        void a_period_that_only_rises_has_no_drawdown() {
            JsonNode out =
                    success("get_risk_stats", "{\"symbol\":\"ACME\",\"from\":\"2023-01-01\",\"to\":\"2023-01-02\"}");

            assertThat(out.get("maxDrawdown").get("pct").toString()).isEqualTo("0.00");
            assertThat(out.get("maxDrawdown").has("peak")).isFalse();
            assertThat(out.get("volatilityPct").isNull()).isTrue(); // one day's return: no spread
        }

        @Test
        void mistakes_come_back_as_failures_the_model_can_fix() {
            assertThat(failure("get_risk_stats", "{\"symbol\":\"ACME\",\"from\":\"2010-01-01\",\"to\":\"2010-12-31\"}"))
                    .isEqualTo("No prices for ACME between 2010-01-01 and 2010-12-31."
                            + " The data covers 2022-12-30 to 2023-12-29.");
            assertThat(failure("get_risk_stats", "{\"symbol\":\"ACME\",\"from\":\"2023-12-31\",\"to\":\"2023-01-01\"}"))
                    .isEqualTo("'from' (2023-12-31) is after 'to' (2023-01-01).");
        }
    }

    @Test
    void an_unknown_ticker_points_to_list_tickers() {
        assertThat(failure("get_quote", "{\"symbol\":\"APPL\"}"))
                .isEqualTo("Unknown ticker 'APPL'. Call list_tickers for the symbols available.");
    }

    @Test
    void list_tickers_names_every_ticker() {
        assertThat(success("list_tickers", "{}").get("tickers").toString())
                .isEqualTo("[{\"symbol\":\"ACME\",\"name\":\"Acme Corp (synthetic test data)\",\"type\":\"EQUITY\","
                        + "\"sector\":\"Industrials\"},{\"symbol\":\"ETFX\",\"name\":\"Test ETF\",\"type\":\"ETF\","
                        + "\"sector\":\"Industrials\"}]");
    }

    @Test
    void profile_quote_and_key_stats() {
        assertThat(success("get_profile", "{\"symbol\":\"ACME\"}")
                        .get("employees")
                        .asInt())
                .isEqualTo(1200);
        assertThat(success("get_quote", "{\"symbol\":\"ACME\"}").toString())
                .isEqualTo("{\"symbol\":\"ACME\",\"price\":110.25,\"previousClose\":109.5,\"currency\":\"USD\","
                        + "\"marketTime\":\"2024-01-04T21:00:00Z\",\"dataAsOf\":\"2023-12-29\"}"); // its last bar
        JsonNode stats = success("get_key_stats", "{\"symbol\":\"ACME\"}").get("keyStats");
        assertThat(stats.get("trailingPE").decimalValue()).isEqualByComparingTo("20.5");
        assertThat(stats.get("nextEarningsDate").asString()).isEqualTo("2024-02-01");
    }

    @Test
    void financials_leave_out_the_lines_the_data_lacks() {
        JsonNode statements = success("get_financials", "{\"symbol\":\"ACME\",\"period\":\"annual\"}")
                .get("statements");

        assertThat(statements.toString())
                .isEqualTo("[{\"periodEnd\":\"2023-12-31\",\"totalRevenue\":5000000,\"netIncome\":500000}]");
        assertThat(failure("get_financials", "{\"symbol\":\"ETFX\",\"period\":\"annual\"}"))
                .isEqualTo("ETFX has no annual financial statements (ETFs have none).");
        assertThat(failure("get_financials", "{\"symbol\":\"ACME\",\"period\":\"monthly\"}"))
                .isEqualTo("'period' must be 'annual' or 'quarterly'.");
    }

    @Test
    void news_is_labelled_as_untrusted() {
        JsonNode out = success("get_news", "{\"symbol\":\"ACME\",\"limit\":3}");

        assertThat(out.get("note").asString()).isEqualTo(GetNewsTool.UNTRUSTED);
        JsonNode article = out.get("articles").get(0);
        assertThat(article.get("untrustedText").asString()).isEqualTo("Acme ships a new anvil");
        assertThat(article.has("link")).isFalse(); // a stranger's URL is of no use to the model
        assertThat(tools.find("get_news").orElseThrow().spec().untrustedOutput())
                .isTrue();
        assertThat(tools.find("get_quote").orElseThrow().spec().untrustedOutput())
                .isFalse();
        assertThat(failure("get_news", "{\"symbol\":\"ACME\",\"limit\":50}"))
                .isEqualTo("'limit' must be a whole number from 1 to 10.");
    }

    @Test
    void headlines_are_cleaned_of_hidden_text_and_cut_to_length() {
        assertThat(Headlines.clean("Acme\u200b ships\n\tanvils\u202e  ")).isEqualTo("Acme ships anvils");
        String longest = Headlines.clean("a".repeat(400));
        assertThat(longest).hasSize(Headlines.MAX_LENGTH).endsWith("…");
        assertThat(Headlines.clean("😀".repeat(400)))
                .hasSize(2 * (Headlines.MAX_LENGTH - 1) + 1); // whole emoji only, then the ellipsis
        assertThat(Headlines.clean(null)).isNull();
    }

    private JsonNode success(String tool, String arguments) {
        ToolResult result = call(tool, arguments);
        assertThat(result).isInstanceOf(ToolResult.Success.class);
        return JSON.readTree(result.observation());
    }

    private String failure(String tool, String arguments) {
        ToolResult result = call(tool, arguments);
        assertThat(result).isInstanceOf(ToolResult.Failure.class);
        return ((ToolResult.Failure) result).message();
    }

    private ToolResult call(String name, String arguments) {
        Tool tool = tools.find(name).orElseThrow();
        return tool.execute(ToolJson.object(arguments));
    }

    private static List<String> dates(JsonNode out) {
        List<String> dates = new ArrayList<>();
        out.get("bars").forEach(bar -> dates.add(bar.get("date").asString()));
        return dates;
    }
}

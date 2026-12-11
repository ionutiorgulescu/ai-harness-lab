package lab.aiharness.app.tools;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.marketdata.MarketDataImporter;
import lab.aiharness.app.paper.PaperAccount;
import lab.aiharness.app.paper.Portfolio;
import lab.aiharness.core.tool.ToolContext;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.Toolbox;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The paper account's tools over real Postgres, with the synthetic ACME ticker priced at 110.25
 * and an account that opens with 100,000 of paper cash.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class PaperToolsTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    @Autowired
    Toolbox tools;

    @Autowired
    PaperAccount account;

    @Autowired
    MarketDataImporter importer;

    @Autowired
    JdbcClient jdbc;

    @TempDir
    Path folder;

    @BeforeEach
    void an_empty_account_and_acme() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        assertThat(importer.importFolder(folder).rejected()).isEmpty();
        jdbc.sql("delete from paper_orders").update();
        jdbc.sql("delete from watchlist").update();
    }

    @Test
    void a_buy_then_a_sale_move_cash_and_shares() {
        JsonNode bought = success("place_paper_order", "{\"symbol\":\"acme\",\"side\":\"buy\",\"quantity\":10}", "k1");
        assertThat(bought.get("symbol").asString()).isEqualTo("ACME"); // upper-cased
        assertThat(bought.get("price").decimalValue()).isEqualByComparingTo("110.25");
        assertThat(bought.get("total").decimalValue()).isEqualByComparingTo("1102.50");
        assertThat(bought.get("cash").decimalValue()).isEqualByComparingTo("98897.50");
        assertThat(bought.get("sharesHeld").asInt()).isEqualTo(10);

        JsonNode sold = success("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"sell\",\"quantity\":4}", "k2");
        assertThat(sold.get("sharesHeld").asInt()).isEqualTo(6);
        assertThat(sold.get("cash").decimalValue()).isEqualByComparingTo("99338.50");

        JsonNode portfolio = success("get_portfolio", "{}", "k3");
        JsonNode position = portfolio.get("positions").get(0);
        assertThat(position.get("shares").asInt()).isEqualTo(6);
        assertThat(position.get("value").decimalValue()).isEqualByComparingTo("661.50");
        assertThat(portfolio.get("totalValue").decimalValue()).isEqualByComparingTo("100000.00");
        assertThat(portfolio.get("profitLoss").decimalValue()).isEqualByComparingTo("0.00");
    }

    @Test
    void the_average_cost_follows_buys_and_a_sale_keeps_it() {
        success("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"buy\",\"quantity\":10}", "k1");
        setPrice("120");
        success("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"buy\",\"quantity\":10}", "k2");
        success("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"sell\",\"quantity\":5}", "k3");

        Portfolio.Position position = account.portfolio().positions().getFirst();
        assertThat(position.shares()).isEqualTo(15);
        assertThat(position.averageCost()).isEqualByComparingTo("115.125"); // (1102.50 + 1200) / 20
        assertThat(position.value()).isEqualByComparingTo("1800");
        assertThat(position.profitLoss()).isEqualByComparingTo("73.125");
    }

    @Test
    void an_order_the_account_cant_cover_is_refused_and_not_placed() {
        assertThat(failure("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"buy\",\"quantity\":1000}", "k1"))
                .isEqualTo("Not enough cash: 1000 ACME at 110.25 costs 110250.00, and the account has 100000.00.");
        assertThat(failure("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"sell\",\"quantity\":1}", "k2"))
                .isEqualTo("The account holds 0 ACME, so it can't sell 1. Paper trading is long only: no short sales.");
        assertThat(failure("place_paper_order", "{\"symbol\":\"NOPE\",\"side\":\"buy\",\"quantity\":1}", "k3"))
                .startsWith("Unknown ticker 'NOPE'.");
        assertThat(failure("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"short\",\"quantity\":1}", "k4"))
                .isEqualTo("'side' must be \"buy\" or \"sell\", not 'short'.");
        assertThat(orders()).isZero();
    }

    @Test
    void the_same_call_run_again_places_one_order() {
        String order = "{\"symbol\":\"ACME\",\"side\":\"buy\",\"quantity\":10}";
        JsonNode first = success("place_paper_order", order, "run-1:call_1");
        JsonNode again = success("place_paper_order", order, "run-1:call_1"); // after a crash, say

        assertThat(again.get("orderId").asLong()).isEqualTo(first.get("orderId").asLong());
        assertThat(again.get("note").asString()).isEqualTo("already placed by an earlier try of this call");
        assertThat(again.get("cash").decimalValue()).isEqualByComparingTo("98897.50");
        assertThat(orders()).isOne();
    }

    @Test
    void an_order_waits_while_another_holds_the_account() throws Exception {
        // Another order in progress, as a second connection: it holds the account's row lock.
        try (Connection other = TestDatabase.connection()) {
            other.setAutoCommit(false);
            other.createStatement().execute("select 1 from paper_account where id = 1 for update");
            // It has spent almost everything, but hasn't committed yet.
            other.createStatement()
                    .execute("insert into paper_orders (idempotency_key, symbol, side, quantity, price)"
                            + " values ('other', 'ACME', 'buy', 900, 110.25)");

            try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
                Future<ToolResult> order = threads.submit(() ->
                        call("place_paper_order", "{\"symbol\":\"ACME\",\"side\":\"buy\",\"quantity\":500}", "k1"));
                Thread.sleep(300);
                assertThat(order).isNotDone(); // waiting for the lock, not reading stale cash

                other.commit();
                assertThat(order.get(5, TimeUnit.SECONDS))
                        .isInstanceOf(ToolResult.Failure.class); // it saw the other order's spending
            }
        }
        assertThat(orders()).isOne();
        assertThat(account.portfolio().cash()).isEqualByComparingTo(new BigDecimal("775"));
    }

    @Test
    void the_watchlist_keeps_one_entry_per_ticker_with_the_latest_reason() {
        JsonNode added = success("add_to_watchlist", "{\"symbol\":\"ACME\",\"reason\":\"Cheap after the dip\"}", "k1");
        assertThat(added.get("note").asString()).isEqualTo("added to the watchlist");
        JsonNode again = success("add_to_watchlist", "{\"symbol\":\"ACME\",\"reason\":\"Earnings soon\"}", "k2");
        assertThat(again.get("note").asString()).isEqualTo("already on the watchlist: reason updated");

        assertThat(account.portfolio().watchlist())
                .singleElement()
                .satisfies(entry -> assertThat(entry.reason()).isEqualTo("Earnings soon"));
        assertThat(failure("add_to_watchlist", "{\"symbol\":\"NOPE\",\"reason\":\"x\"}", "k3"))
                .startsWith("Unknown ticker 'NOPE'.");
    }

    private void setPrice(String price) {
        jdbc.sql("update securities set price = :price where symbol = 'ACME'")
                .param("price", new BigDecimal(price))
                .update();
    }

    private int orders() {
        return jdbc.sql("select count(*) from paper_orders")
                .query(Integer.class)
                .single();
    }

    private JsonNode success(String tool, String arguments, String key) {
        ToolResult result = call(tool, arguments, key);
        assertThat(result).isInstanceOf(ToolResult.Success.class);
        return JSON.readTree(result.observation());
    }

    private String failure(String tool, String arguments, String key) {
        ToolResult result = call(tool, arguments, key);
        assertThat(result).isInstanceOf(ToolResult.Failure.class);
        return ((ToolResult.Failure) result).message();
    }

    private ToolResult call(String name, String arguments, String key) {
        return tools.find(name).orElseThrow().execute(ToolJson.object(arguments), new ToolContext(key));
    }
}

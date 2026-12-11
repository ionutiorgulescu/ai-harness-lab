package lab.aiharness.app.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import lab.aiharness.app.ApiContract;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.ToolContext;
import lab.aiharness.core.tool.ToolResult;
import lab.aiharness.core.tool.Toolbox;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Market data as a read-through cache (ADR 0020), with a fake Yahoo: the tools fetch a ticker
 * the data doesn't have, or whose data is stale, and answer from Postgres after that. A failed
 * refresh keeps the old data and says so; the caps hold; news is never cut.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"harness.market-data.refresh-pause=0s", "harness.market-data.max-new-tickers-per-run=2"})
@DirtiesContext
@Import(LiveMarketDataTest.FakeYahoo.class)
class LiveMarketDataTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
        registry.add("harness.market-data.live", () -> "true"); // with the fake below, not Yahoo
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /**
     * Stands in for the download script: writes the ACME fixture under the symbol asked for, if
     * "Yahoo" lists it. Counts every download.
     */
    @TestConfiguration
    static class FakeYahoo {
        final Set<String> listed = ConcurrentHashMap.newKeySet();
        final List<String> downloads = new CopyOnWriteArrayList<>();
        final Map<String, String> newsIds = new ConcurrentHashMap<>();
        volatile boolean down;
        volatile @Nullable CountDownLatch hold;

        @Bean
        @Primary
        SnapshotDownload fakeDownload(MarketDataProperties properties) {
            return new SnapshotDownload(properties) {
                @Override
                boolean fetch(String symbol, Path folder) {
                    downloads.add(symbol);
                    CountDownLatch latch = hold;
                    try {
                        if (latch != null && !latch.await(10, TimeUnit.SECONDS)) {
                            return false;
                        }
                        if (down || !listed.contains(symbol)) {
                            return false;
                        }
                        Files.writeString(
                                folder.resolve(symbol + ".json"),
                                snapshot(symbol).toString());
                        return true;
                    } catch (IOException e) {
                        throw new java.io.UncheckedIOException(e);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return false;
                    }
                }
            };
        }

        private ObjectNode snapshot(String symbol) throws IOException {
            ObjectNode tree;
            try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
                tree = (ObjectNode) JSON.readTree(in);
            }
            tree.put("symbol", symbol);
            tree.put("fetchedAt", Instant.now().toString());
            ((ObjectNode) tree.get("news").get(0)).put("id", newsIds.getOrDefault(symbol, "n1"));
            return tree;
        }
    }

    @Autowired
    FakeYahoo yahoo;

    @Autowired
    Toolbox tools;

    @Autowired
    JdbcClient jdbc;

    @LocalServerPort
    int port;

    @BeforeEach
    void reset() {
        yahoo.listed.clear();
        yahoo.downloads.clear();
        yahoo.newsIds.clear();
        yahoo.down = false;
        yahoo.hold = null;
    }

    /** The database is shared with other test classes: leave only what was there. */
    @AfterEach
    void remove_the_tickers_fetched_here() {
        jdbc.sql("delete from securities where symbol in (:symbols)")
                .param("symbols", MINE)
                .update();
    }

    private static final List<String> MINE =
            List.of("NEWA", "OLDB", "NOPEX", "CAPA", "CAPB", "CAPC", "NEWS", "REFA", "REFB");

    @Test
    void a_ticker_not_in_the_data_is_fetched_on_first_use_and_then_read_from_it() throws Exception {
        yahoo.listed.add("NEWA");
        String run = UUID.randomUUID().toString();

        JsonNode quote = success(call("get_quote", "NEWA", run));
        assertThat(quote.get("price").decimalValue()).isEqualByComparingTo("110.25");
        assertThat(quote.get("dataAsOf").asString()).isEqualTo("2023-12-29"); // the fixture's last bar
        assertThat(quote.has("dataWarning")).isFalse();
        success(call("get_profile", "NEWA", run));

        assertThat(yahoo.downloads).containsExactly("NEWA"); // once: the second call read Postgres
        assertThat(jdbc.sql("select added_by_run::text from securities where symbol = 'NEWA'")
                        .query(String.class)
                        .single())
                .isEqualTo(run);
    }

    @Test
    void stale_data_is_fetched_again_and_a_failed_refresh_keeps_it_with_a_warning() throws Exception {
        yahoo.listed.add("OLDB");
        success(call("get_quote", "OLDB", null));
        age("OLDB", Duration.ofHours(13)); // older than max-age (12 h)

        success(call("get_quote", "OLDB", null));
        assertThat(yahoo.downloads).containsExactly("OLDB", "OLDB");

        age("OLDB", Duration.ofHours(13));
        yahoo.down = true;
        JsonNode quote = success(call("get_quote", "OLDB", null));
        assertThat(quote.get("price").decimalValue()).isEqualByComparingTo("110.25"); // the old data
        assertThat(quote.get("dataWarning").asString()).startsWith("Couldn't refresh OLDB from Yahoo Finance");
    }

    @Test
    void a_ticker_yahoo_does_not_know_is_a_failure_the_model_can_read() {
        ToolResult result = call("get_quote", "NOPEX", null);

        assertThat(result).isInstanceOf(ToolResult.Failure.class);
        assertThat(result.observation()).contains("No data for 'NOPEX'").contains("BRK-B");
    }

    @Test
    void one_run_may_add_only_so_many_tickers_and_never_a_malformed_one() {
        yahoo.listed.addAll(List.of("CAPA", "CAPB", "CAPC"));
        String run = UUID.randomUUID().toString();

        assertThat(call("get_quote", "CAPA", run)).isInstanceOf(ToolResult.Success.class);
        assertThat(call("get_quote", "CAPB", run)).isInstanceOf(ToolResult.Success.class);
        ToolResult third = call("get_quote", "CAPC", run); // max-new-tickers-per-run is 2 here
        assertThat(third.observation()).contains("This run has already added 2 new tickers");
        assertThat(call("get_quote", "CAPA", run)).isInstanceOf(ToolResult.Success.class); // not new

        assertThat(call("get_quote", "A;RM -RF", null).observation()).contains("is not a ticker symbol");
        assertThat(yahoo.downloads).containsExactly("CAPA", "CAPB"); // nothing for the refused ones
    }

    @Test
    void news_is_added_to_across_fetches_so_past_runs_keep_their_sources() throws Exception {
        yahoo.listed.add("NEWS");
        yahoo.newsIds.put("NEWS", "first");
        success(call("get_news", "NEWS", null));
        age("NEWS", Duration.ofHours(13));
        yahoo.newsIds.put("NEWS", "second");
        success(call("get_news", "NEWS", null));

        assertThat(jdbc.sql("select id from news where symbol = 'NEWS' order by id")
                        .query(String.class)
                        .list())
                .containsExactly("first", "second");
    }

    @Test
    void refresh_all_runs_in_the_background_one_at_a_time() throws Exception {
        yahoo.listed.addAll(List.of("REFA", "REFB"));
        success(call("get_quote", "REFA", null));
        success(call("get_quote", "REFB", null));
        int tickers =
                jdbc.sql("select count(*) from securities").query(Integer.class).single();
        yahoo.downloads.clear();
        CountDownLatch latch = new CountDownLatch(1);
        yahoo.hold = latch;

        HttpResponse<String> started = send("POST", "/market/refresh");
        assertThat(started.statusCode()).isEqualTo(202);
        assertThat(JSON.readTree(started.body()).get("total").asInt()).isEqualTo(tickers);
        assertThat(send("POST", "/market/refresh").statusCode()).isEqualTo(409); // one at a time

        latch.countDown();
        JsonNode status = finished();
        assertThat(status.get("live").asBoolean()).isTrue();
        assertThat(status.get("asOf").asString()).isEqualTo("2023-12-29");
        JsonNode refresh = status.get("refresh");
        assertThat(refresh.get("done").asInt()).isEqualTo(tickers);
        assertThat(refresh.has("finishedAt")).isTrue();
        // tickers fake Yahoo doesn't list (other tests' fixtures) failed, and kept their data
        assertThat(refresh.get("failed").valueStream().map(JsonNode::asString)).doesNotContain("REFA", "REFB");
        assertThat(yahoo.downloads).contains("REFA", "REFB").hasSize(tickers);
    }

    private ToolResult call(String tool, String symbol, @Nullable String run) {
        JsonObject arguments = JsonObject.builder().put("symbol", symbol).build();
        var found = tools.find(tool).orElseThrow();
        return run == null ? found.execute(arguments) : found.execute(arguments, new ToolContext(run + ":call"));
    }

    private static JsonNode success(ToolResult result) {
        assertThat(result).isInstanceOf(ToolResult.Success.class);
        return JSON.readTree(result.observation());
    }

    private void age(String symbol, Duration by) {
        jdbc.sql("update securities set fetched_at = fetched_at - make_interval(secs => :secs) where symbol = :symbol")
                .param("secs", by.toSeconds())
                .param("symbol", symbol)
                .update();
    }

    private JsonNode finished() throws Exception {
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (System.nanoTime() < deadline) {
            JsonNode status = JSON.readTree(send("GET", "/market/status").body());
            if (status.has("refresh") && !status.get("refresh").get("running").asBoolean()) {
                return status;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("The refresh didn't finish in 10 seconds");
    }

    /** Sends a request and checks the response against the contract. */
    private HttpResponse<String> send(String method, String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return ApiContract.check(
                request.method(), HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString()));
    }
}

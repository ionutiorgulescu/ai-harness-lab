package lab.aiharness.app.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import lab.aiharness.app.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The CSV export of the synthetic ACME snapshot (2022-12-30 to 2023-12-29). */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class MarketDataFilesTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @Autowired
    MarketDataFiles export;

    @Autowired
    MarketDataImporter importer;

    @TempDir
    Path folder;

    @BeforeEach
    void load_acme() throws Exception {
        try (var in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        assertThat(importer.importFolder(folder).rejected()).isEmpty();
    }

    @Test
    void prices_are_one_file_per_ticker_with_exact_decimals() {
        String prices = text(export.files(), "prices/ACME.csv");

        assertThat(prices.lines().toList())
                .hasSize(1 + 261)
                .startsWith("date,open,high,low,close,adj_close,volume")
                .anyMatch(line -> line.startsWith("2022-12-30,") && line.contains(",100,") && line.contains(",98,"))
                .anyMatch(line -> line.startsWith("2023-01-03,") && line.contains(",98.123456789012345,"));
    }

    @Test
    void every_file_is_described_and_news_is_left_out() {
        Map<String, byte[]> files = export.files();

        assertThat(files)
                .containsKeys(
                        "README.md",
                        "securities.csv",
                        "dividends.csv",
                        "splits.csv",
                        "financials.csv",
                        "prices/ACME.csv");
        assertThat(files.keySet()).noneMatch(path -> path.contains("news"));
        assertThat(text(files, "README.md")).contains("prices/SYMBOL.csv", "adj_close", "financials.csv");
        assertThat(text(files, "securities.csv").lines().findFirst())
                .hasValue("symbol,name,quote_type,exchange,currency,sector,industry,country,employees,"
                        + "price,previous_close,market_time");
        assertThat(text(files, "financials.csv").lines().findFirst().orElseThrow())
                .startsWith("symbol,period_type,period_end,total_revenue,");
    }

    @Test
    void the_fingerprint_stays_the_same_until_the_data_changes() throws Exception {
        String before = export.fingerprint().orElseThrow();
        assertThat(export.fingerprint()).hasValue(before);

        // A newer snapshot of the same ticker (the next test's set-up loads the original again).
        String acme = Files.readString(folder.resolve("ACME.json"));
        Files.writeString(
                folder.resolve("ACME.json"), acme.replace("2024-01-05T10:00:00.000Z", "2024-02-05T10:00:00.000Z"));
        assertThat(importer.importFolder(folder).rejected()).isEmpty();

        assertThat(export.fingerprint()).isPresent().isNotEqualTo(java.util.Optional.of(before));
    }

    private static String text(Map<String, byte[]> files, String path) {
        return new String(files.get(path), StandardCharsets.UTF_8);
    }
}

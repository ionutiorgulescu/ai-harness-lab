package lab.aiharness.app.marketdata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import lab.aiharness.app.TestDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The importer against real Postgres, with the migration applied by Flyway at start-up. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class MarketDataImporterTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @Autowired
    MarketDataImporter importer;

    @Autowired
    JdbcClient jdbc;

    @TempDir
    Path folder;

    @BeforeEach
    void empty_tables() {
        jdbc.sql("delete from securities").update();
    }

    @Test
    void imports_every_part_of_a_snapshot() throws IOException {
        copy("ACME.json", "ACME.json");

        var report = importer.importFolder(folder);

        assertThat(report.imported()).containsExactly("ACME.json");
        assertThat(report.rejected()).isEmpty();
        assertThat(count("daily_prices")).isEqualTo(261);
        assertThat(count("dividends")).isEqualTo(1);
        assertThat(count("splits")).isEqualTo(1);
        assertThat(count("financial_statements")).isEqualTo(2);
        assertThat(count("news")).isEqualTo(1);
        // Exact decimals: every digit from the file, no float rounding.
        assertThat(jdbc.sql("select adj_close from daily_prices where date = :date")
                        .param("date", LocalDate.of(2023, 1, 3))
                        .query(BigDecimal.class)
                        .single())
                .isEqualByComparingTo("98.123456789012345");
        assertThat(jdbc.sql("select key_stats ->> 'trailingPE' from securities")
                        .query(String.class)
                        .single())
                .isEqualTo("20.5");
        assertThat(jdbc.sql("select source from securities").query(String.class).single())
                .isEqualTo("yahoo-finance2@0.0.0-synthetic");
    }

    @Test
    void importing_again_replaces_instead_of_adding() throws IOException {
        copy("ACME.json", "ACME.json");

        importer.importFolder(folder);
        importer.importFolder(folder);

        assertThat(count("securities")).isEqualTo(1);
        assertThat(count("daily_prices")).isEqualTo(261);
    }

    @Test
    void a_bad_file_is_rejected_and_the_others_still_load() throws IOException {
        copy("ACME.json", "ACME.json");
        Files.writeString(folder.resolve("BROKEN.json"), "{\"symbol\": \"BROKEN\"}");
        Files.writeString(folder.resolve("TRUNCATED.json"), "{\"symbol\": ");
        copy("ACME.json", "OTHER.json"); // valid, but holds ACME
        Files.writeString(folder.resolve("manifest.json"), "{\"not\": \"a ticker\"}");

        var report = importer.importFolder(folder);

        assertThat(report.imported()).containsExactly("ACME.json");
        assertThat(report.rejected()).containsOnlyKeys("BROKEN.json", "TRUNCATED.json", "OTHER.json");
        assertThat(report.rejected().get("BROKEN.json"))
                .anySatisfy(p -> assertThat(p).contains("prices"));
        assertThat(report.rejected().get("TRUNCATED.json"))
                .singleElement()
                .asString()
                .startsWith("not valid JSON");
        assertThat(report.rejected())
                .containsEntry("OTHER.json", java.util.List.of("holds ACME, but the file name says OTHER"));
        assertThat(count("securities")).isEqualTo(1);
    }

    @Test
    void a_missing_folder_is_an_error() {
        assertThatThrownBy(() -> importer.importFolder(folder.resolve("nope")))
                .hasMessageStartingWith("Not a folder: ");
    }

    private void copy(String resource, String as) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/snapshots/" + resource)) {
            Files.write(folder.resolve(as), in.readAllBytes());
        }
    }

    private long count(String table) {
        // Table names come from this test, never from input.
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }
}

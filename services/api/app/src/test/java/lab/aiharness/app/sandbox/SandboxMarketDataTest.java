package lab.aiharness.app.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import lab.aiharness.app.TestDatabase;
import lab.aiharness.app.marketdata.MarketDataImporter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * The whole path with the app's own beans: the ACME snapshot imported into Postgres, exported
 * to the data volume, and read by code in the sandbox. Run with {@code ./gradlew :app:sandboxTest}.
 */
@Tag("sandbox")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
class SandboxMarketDataTest {

    @DynamicPropertySource
    static void services(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
        registry.add("harness.sandbox.image", () -> System.getProperty("harness.sandbox.test-image", "sandbox:test"));
    }

    @Autowired
    MarketDataImporter importer;

    @Autowired
    SandboxRunner sandbox;

    @Autowired
    SandboxData data;

    @Autowired
    DockerEngine docker;

    @AfterEach
    void remove_the_data_volume() {
        data.volume().ifPresent(docker::removeVolume);
    }

    @Test
    void code_computes_a_total_return_from_the_imported_prices(@TempDir Path folder) throws Exception {
        try (var in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            Files.write(folder.resolve("ACME.json"), in.readAllBytes());
        }
        assertThat(importer.importFolder(folder).rejected()).isEmpty();

        // As the README in /data says: adj_close, from the last close before the period.
        Execution run = sandbox.run("""
                import pandas as pd
                prices = pd.read_csv("/data/prices/ACME.csv", parse_dates=["date"], index_col="date")
                start = prices.loc[:"2022-12-31", "adj_close"].iloc[-1]
                end = prices.loc[:"2023-12-31", "adj_close"].iloc[-1]
                print(f"{end / start - 1:.2%}")
                print(open("/data/README.md").readline().strip())
                """);

        assertThat(run.stderr()).isEmpty();
        assertThat(run.stdout()).isEqualTo("27.50%\n# Market data\n");
    }
}

package lab.aiharness.app.marketdata;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Runs the import when the app is started with {@code --harness.market-data.import=<folder>}
 * (what {@code ./gradlew :app:importMarketData} does), like a NestJS standalone app used as a
 * CLI command. A rejected file fails the start-up, so the command exits with a non-zero code.
 */
@Component
@ConditionalOnProperty("harness.market-data.import")
class ImportCommand implements ApplicationRunner {

    private final MarketDataImporter importer;
    private final Path folder;

    ImportCommand(MarketDataImporter importer, @Value("${harness.market-data.import}") Path folder) {
        this.importer = importer;
        this.folder = folder;
    }

    @Override
    public void run(ApplicationArguments args) {
        MarketDataImporter.Report report = importer.importFolder(folder);
        if (!report.rejected().isEmpty()) {
            throw new IllegalStateException(report.rejected().size() + " snapshot files were rejected: "
                    + report.rejected().keySet());
        }
    }
}

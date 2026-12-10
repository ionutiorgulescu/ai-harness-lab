package lab.aiharness.app.marketdata;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Imports a folder of snapshot files: {@code <SYMBOL>.json}, one per ticker. Each file is
 * checked against the schema first; a file that fails is reported and skipped, the rest still
 * load. Importing the same folder again gives the same tables.
 */
@Service
public class MarketDataImporter {

    private static final Logger log = LoggerFactory.getLogger(MarketDataImporter.class);

    /** Written by the snapshot script next to the ticker files; describes the run, not a ticker. */
    private static final String MANIFEST = "manifest.json";

    private final MarketDataRepository repository;
    private final SnapshotSchema schema = new SnapshotSchema();
    // Decimals stay BigDecimal from the file to the database; Jackson's default reads them as double.
    private final JsonMapper json = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .build();

    MarketDataImporter(MarketDataRepository repository) {
        this.repository = repository;
    }

    /** What an import did: the symbols loaded, and each rejected file with its problems. */
    public record Report(List<String> imported, Map<String, List<String>> rejected) {}

    public Report importFolder(Path folder) {
        List<String> imported = new ArrayList<>();
        Map<String, List<String>> rejected = new LinkedHashMap<>();
        for (Path file : snapshotFiles(folder)) {
            String name = file.getFileName().toString();
            List<String> problems = importFile(file, name.substring(0, name.length() - ".json".length()));
            if (problems.isEmpty()) {
                imported.add(name);
            } else {
                rejected.put(name, problems);
                log.warn("Rejected {}: {}", name, problems);
            }
        }
        log.info("Imported {} snapshot files, rejected {}", imported.size(), rejected.size());
        return new Report(List.copyOf(imported), Map.copyOf(rejected));
    }

    /** Problems that kept the file out; empty when it was imported. */
    private List<String> importFile(Path file, String expectedSymbol) {
        JsonNode tree;
        try {
            tree = json.readTree(file.toFile());
        } catch (JacksonException e) {
            return List.of("not valid JSON: " + e.getOriginalMessage());
        }
        List<String> problems = schema.check(tree);
        if (!problems.isEmpty()) {
            return problems;
        }
        TickerSnapshot snapshot = json.treeToValue(tree, TickerSnapshot.class);
        if (!snapshot.symbol().equals(expectedSymbol)) {
            return List.of("holds " + snapshot.symbol() + ", but the file name says " + expectedSymbol);
        }
        repository.replace(snapshot);
        log.info(
                "Imported {}: {} prices, {} statements, {} news",
                snapshot.symbol(),
                snapshot.prices().bars().size(),
                snapshot.financials().annual().size()
                        + snapshot.financials().quarterly().size(),
                snapshot.news().size());
        return List.of();
    }

    private static List<Path> snapshotFiles(Path folder) {
        if (!Files.isDirectory(folder)) {
            throw new IllegalArgumentException("Not a folder: " + folder);
        }
        try (Stream<Path> files = Files.list(folder)) {
            return files.filter(file -> {
                        String name = file.getFileName().toString();
                        return name.endsWith(".json") && !name.equals(MANIFEST);
                    })
                    .sorted()
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

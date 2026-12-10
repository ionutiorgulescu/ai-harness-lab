package lab.aiharness.app.marketdata;

import com.networknt.schema.Error;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import tools.jackson.databind.JsonNode;

/**
 * Checks a snapshot file against {@code contracts/market-snapshot.schema.json}, the same schema
 * the TypeScript snapshot script writes with (like ajv's {@code validate} there).
 */
final class SnapshotSchema {

    private static final String RESOURCE = "/contracts/market-snapshot.schema.json";
    private static final String ID = "urn:harness-lab:market-snapshot:v1";

    private final Schema tickerSnapshot;

    SnapshotSchema() {
        String text = read(RESOURCE);
        // The file only holds definitions; a snapshot file is its TickerSnapshot.
        SchemaRegistry registry =
                SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, b -> b.schemas(Map.of(ID, text)));
        this.tickerSnapshot = registry.getSchema(SchemaLocation.of(ID + "#/$defs/TickerSnapshot"));
    }

    /**
     * What is wrong with the file, as {@code "<JSON Pointer>: <message>"} (e.g. {@code
     * /prices/bars/1/date}); empty if it is valid.
     */
    List<String> check(JsonNode snapshot) {
        return tickerSnapshot.validate(snapshot).stream()
                .map(SnapshotSchema::describe)
                .toList();
    }

    private static String describe(Error error) {
        String path = error.getInstanceLocation().toString();
        // The schema's date and time patterns are hundreds of characters long: name them only.
        String message =
                error.getMessage().replaceFirst("does not match the regex pattern .*", "is not in the required format");
        return (path.isEmpty() ? "(root)" : path) + ": " + message;
    }

    private static String read(String resource) {
        try (InputStream in = Objects.requireNonNull(
                SnapshotSchema.class.getResourceAsStream(resource), () -> resource + " is not on the classpath")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

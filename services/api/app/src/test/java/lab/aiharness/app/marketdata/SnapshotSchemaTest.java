package lab.aiharness.app.marketdata;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class SnapshotSchemaTest {

    private final SnapshotSchema schema = new SnapshotSchema();
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void a_valid_snapshot_has_no_problems() throws IOException {
        assertThat(schema.check(acme())).isEmpty();
    }

    @Test
    void problems_name_the_json_path() throws IOException {
        ObjectNode snapshot = acme();
        snapshot.remove("news");
        ((ObjectNode) snapshot.get("prices").get("bars").get(1)).put("date", "2023-02-30");
        ((ObjectNode) snapshot.get("prices").get("bars").get(2)).put("volume", "lots");

        assertThat(schema.check(snapshot))
                .containsExactlyInAnyOrder(
                        "(root): required property 'news' not found",
                        "/prices/bars/1/date: is not in the required format", // there is no 30 February
                        "/prices/bars/2/volume: string found, integer expected");
    }

    private ObjectNode acme() throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/snapshots/ACME.json")) {
            JsonNode tree = json.readTree(in);
            return (ObjectNode) tree;
        }
    }
}

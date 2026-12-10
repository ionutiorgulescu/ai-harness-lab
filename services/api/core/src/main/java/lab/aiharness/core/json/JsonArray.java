package lab.aiharness.core.json;

import java.util.List;

/** A JSON array. Immutable: the list is copied on the way in. */
public record JsonArray(List<Json> elements) implements Json {

    public JsonArray {
        elements = List.copyOf(elements); // also rejects null elements
    }

    public static JsonArray of(Json... elements) {
        return new JsonArray(List.of(elements));
    }
}

package lab.aiharness.core.json;

import static java.util.Objects.requireNonNull;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * A JSON object. Keys keep their insertion order, so the same value always writes the same text
 * (stable prompts, stable tests). Immutable: the map is copied on the way in.
 */
public record JsonObject(Map<String, Json> members) implements Json {

    public JsonObject {
        members = Collections.unmodifiableMap(new LinkedHashMap<>(requireNonNull(members, "members")));
    }

    public static JsonObject empty() {
        return new JsonObject(Map.of());
    }

    public static Builder builder() {
        return new Builder();
    }

    public Optional<Json> get(String name) {
        return Optional.ofNullable(members.get(name));
    }

    /** Builds an object in order: {@code JsonObject.builder().put("type", "object").build()}. */
    public static final class Builder {
        private final LinkedHashMap<String, Json> members = new LinkedHashMap<>();

        private Builder() {}

        public Builder put(String name, Json value) {
            members.put(requireNonNull(name, "name"), requireNonNull(value, "value"));
            return this;
        }

        public Builder put(String name, String value) {
            return put(name, Json.of(value));
        }

        public Builder put(String name, long value) {
            return put(name, Json.of(value));
        }

        public Builder put(String name, boolean value) {
            return put(name, Json.of(value));
        }

        public JsonObject build() {
            return new JsonObject(members);
        }
    }
}

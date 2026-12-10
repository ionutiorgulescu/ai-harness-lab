package lab.aiharness.core.json;

/**
 * A JSON value, like TypeScript's {@code string | number | boolean | null | JsonValue[] | { [k:
 * string]: JsonValue }}. Sealed: a {@code switch} over it must handle every kind, and the
 * compiler checks that it does.
 */
public sealed interface Json permits JsonObject, JsonArray, JsonString, JsonNumber, JsonBoolean, JsonNull {

    /** Compact JSON text, keys in insertion order. */
    default String write() {
        StringBuilder out = new StringBuilder();
        JsonWriter.write(this, out, false);
        return out.toString();
    }

    /**
     * Compact JSON text with object keys sorted: equal content gives equal text, whatever order
     * the keys were written in. For comparing values, not for showing them.
     */
    default String writeCanonical() {
        StringBuilder out = new StringBuilder();
        JsonWriter.write(this, out, true);
        return out.toString();
    }

    static JsonString of(String value) {
        return new JsonString(value);
    }

    static JsonNumber of(long value) {
        return JsonNumber.of(value);
    }

    static JsonBoolean of(boolean value) {
        return JsonBoolean.of(value);
    }
}

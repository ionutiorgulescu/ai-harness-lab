package lab.aiharness.core.json;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Writes compact JSON text (RFC 8259). */
final class JsonWriter {

    private JsonWriter() {}

    static void write(Json value, StringBuilder out, boolean sortKeys) {
        switch (value) {
            case JsonObject object -> writeObject(object, out, sortKeys);
            case JsonArray array -> writeArray(array, out, sortKeys);
            case JsonString string -> writeString(string.value(), out);
            // Plain digits: BigDecimal's toString() writes 5000000 with its zeros stripped as 5E+6.
            case JsonNumber number -> out.append(number.value().toPlainString());
            case JsonBoolean bool -> out.append(bool.value());
            case JsonNull ignored -> out.append("null");
        }
    }

    private static void writeObject(JsonObject object, StringBuilder out, boolean sortKeys) {
        out.append('{');
        boolean first = true;
        List<Map.Entry<String, Json>> members = new ArrayList<>(object.members().entrySet());
        if (sortKeys) {
            members.sort(Map.Entry.comparingByKey());
        }
        for (Map.Entry<String, Json> member : members) {
            if (!first) {
                out.append(',');
            }
            first = false;
            writeString(member.getKey(), out);
            out.append(':');
            write(member.getValue(), out, sortKeys);
        }
        out.append('}');
    }

    private static void writeArray(JsonArray array, StringBuilder out, boolean sortKeys) {
        out.append('[');
        for (int i = 0; i < array.elements().size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            write(array.elements().get(i), out, sortKeys);
        }
        out.append(']');
    }

    private static void writeString(String value, StringBuilder out) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}

package lab.aiharness.app.json;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonBoolean;
import lab.aiharness.core.json.JsonNull;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.json.JsonString;
import org.jspecify.annotations.Nullable;

/**
 * Converts between core's JSON values and the plain Java values Jackson reads free-form JSON into
 * (Map, List, String, Number, Boolean, null): the generated client types tool arguments and
 * schemas as {@code Object}. Tools use it too, to turn JSON text (schemas, jsonb) into core values.
 */
public final class JsonValues {

    private JsonValues() {}

    public static Json toCore(@Nullable Object value) {
        return switch (value) {
            case null -> JsonNull.INSTANCE;
            case Map<?, ?> map -> toCoreObject(map);
            case List<?> list ->
                new JsonArray(list.stream().map(JsonValues::toCore).toList());
            case String string -> new JsonString(string);
            case Boolean bool -> JsonBoolean.of(bool);
            case BigDecimal number -> new JsonNumber(number);
            case BigInteger number -> new JsonNumber(new BigDecimal(number));
            case Integer number -> JsonNumber.of(number);
            case Long number -> JsonNumber.of(number);
            case Double number -> JsonNumber.of(number);
            default ->
                throw new IllegalArgumentException(
                        "Not a JSON value: " + value.getClass().getName());
        };
    }

    public static JsonObject toCoreObject(@Nullable Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("Expected a JSON object");
        }
        Map<String, Json> members = new LinkedHashMap<>();
        map.forEach((key, member) -> members.put(String.valueOf(key), toCore(member)));
        return new JsonObject(members);
    }

    public static @Nullable Object toWire(Json value) {
        return switch (value) {
            case JsonObject object -> toWireObject(object);
            case JsonArray array -> {
                List<@Nullable Object> elements = new ArrayList<>();
                array.elements().forEach(element -> elements.add(toWire(element)));
                yield elements;
            }
            case JsonString string -> string.value();
            case JsonNumber number -> number.value();
            case JsonBoolean bool -> bool.value();
            case JsonNull ignored -> null;
        };
    }

    public static Map<String, @Nullable Object> toWireObject(JsonObject object) {
        Map<String, @Nullable Object> members = new LinkedHashMap<>();
        object.members().forEach((key, member) -> members.put(key, toWire(member)));
        return members;
    }
}

package lab.aiharness.core.json;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class JsonTest {

    @Test
    void writes_compact_json_with_keys_in_insertion_order() {
        JsonObject schema = JsonObject.builder()
                .put("type", "object")
                .put(
                        "properties",
                        JsonObject.builder()
                                .put(
                                        "symbol",
                                        JsonObject.builder()
                                                .put("type", "string")
                                                .build())
                                .build())
                .put("required", JsonArray.of(Json.of("symbol")))
                .put("additionalProperties", false)
                .build();

        assertThat(schema.write())
                .isEqualTo("{\"type\":\"object\",\"properties\":{\"symbol\":{\"type\":\"string\"}},"
                        + "\"required\":[\"symbol\"],\"additionalProperties\":false}");
    }

    @Test
    void the_canonical_form_sorts_keys_at_every_depth() {
        JsonObject a = JsonObject.builder()
                .put("b", 1)
                .put("a", JsonObject.builder().put("d", 1).put("c", 2).build())
                .build();
        JsonObject b = JsonObject.builder()
                .put("a", JsonObject.builder().put("c", 2).put("d", 1).build())
                .put("b", 1)
                .build();

        assertThat(a.write()).isNotEqualTo(b.write());
        assertThat(a.writeCanonical()).isEqualTo(b.writeCanonical()).isEqualTo("{\"a\":{\"c\":2,\"d\":1},\"b\":1}");
    }

    @Test
    void writes_every_kind_of_value() {
        JsonArray all = JsonArray.of(
                Json.of("text"),
                Json.of(42),
                JsonNumber.of(-1.5),
                JsonBoolean.TRUE,
                JsonBoolean.FALSE,
                JsonNull.INSTANCE,
                JsonArray.of(),
                JsonObject.empty());

        assertThat(all.write()).isEqualTo("[\"text\",42,-1.5,true,false,null,[],{}]");
    }

    @Test
    void numbers_are_written_as_plain_digits() {
        // BigDecimal can hold 5000000 as 5E+6 (after stripTrailingZeros); JSON readers and models
        // should still see 5000000.
        JsonArray numbers = JsonArray.of(
                new JsonNumber(new BigDecimal("5000000").stripTrailingZeros()),
                new JsonNumber(new BigDecimal("1E-7")),
                new JsonNumber(new BigDecimal("100.00")));

        assertThat(numbers.write()).isEqualTo("[5000000,0.0000001,100.00]");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
            delimiter = '|',
            value = {
                "quote and backslash | say \"hi\" \\ bye | \"say \\\"hi\\\" \\\\ bye\"",
                "non-ASCII passes through | Société €5 | \"Société €5\"",
            })
    void escapes_strings(String ignoredCase, String value, String expected) {
        assertThat(Json.of(value).write()).isEqualTo(expected);
    }

    @Test
    void escapes_control_characters() {
        assertThat(Json.of("a\nb\tc\rd\be\ff\u0001g").write()).isEqualTo("\"a\\nb\\tc\\rd\\be\\ff\\u0001g\"");
    }

    @Test
    void numbers_stay_exact() {
        assertThat(JsonNumber.of(0.1).write()).isEqualTo("0.1"); // a double would print 0.1000000000000000055...
        assertThat(Json.of(Long.MAX_VALUE).write()).isEqualTo("9223372036854775807");
        assertThat(new JsonNumber(new BigDecimal("187.50")).write()).isEqualTo("187.50");
    }

    @ParameterizedTest
    @CsvSource({"NaN", "Infinity", "-Infinity"})
    void numbers_json_cannot_write_are_rejected(double value) {
        assertThatThrownBy(() -> JsonNumber.of(value))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("finite");
    }

    @Test
    void values_cannot_change_after_they_are_built() {
        Map<String, Json> members = new HashMap<>(Map.of("a", Json.of(1)));
        List<Json> elements = new ArrayList<>(List.of(Json.of(1)));
        JsonObject object = new JsonObject(members);
        JsonArray array = new JsonArray(elements);

        members.put("b", Json.of(2));
        elements.add(Json.of(2));

        assertThat(object.write()).isEqualTo("{\"a\":1}");
        assertThat(array.write()).isEqualTo("[1]");
        assertThatThrownBy(() -> object.members().put("c", Json.of(3)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void equal_content_means_equal_values() {
        // Records compare by content, like a deep-equal in TypeScript tests.
        assertThat(JsonObject.builder().put("a", 1).build()).isEqualTo(new JsonObject(Map.of("a", Json.of(1))));
        assertThat(JsonObject.builder().put("a", 1).build().get("a")).contains(Json.of(1));
        assertThat(JsonObject.empty().get("missing")).isEmpty();
    }

    @Test
    void a_java_null_is_never_a_json_value() {
        assertThatThrownBy(() -> JsonObject.builder().put("a", (Json) null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> JsonArray.of((Json) null)).isInstanceOf(NullPointerException.class);
    }
}

package lab.aiharness.app.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import lab.aiharness.core.json.Json;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class JsonValuesTest {

    private static final JsonMapper JACKSON = JsonMapper.builder().build();

    @Test
    void any_json_survives_the_round_trip_through_jackson() {
        String text = "{\"s\":\"KO\",\"i\":5,\"big\":12345678901234,\"d\":0.1,\"t\":true,\"n\":null,"
                + "\"a\":[1,\"x\",{\"k\":[]}],\"o\":{}}";

        Json value = JsonValues.toCore(JACKSON.readValue(text, Object.class));

        assertThat(value.write()).isEqualTo(text);
        assertThat(JACKSON.writeValueAsString(JsonValues.toWire(value))).isEqualTo(text);
    }

    @Test
    void tool_arguments_must_be_an_object() {
        assertThatThrownBy(() -> JsonValues.toCoreObject(java.util.List.of(1))).hasMessage("Expected a JSON object");
    }
}

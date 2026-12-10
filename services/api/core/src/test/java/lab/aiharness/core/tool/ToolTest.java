package lab.aiharness.core.tool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import lab.aiharness.core.json.Json;
import lab.aiharness.core.json.JsonArray;
import lab.aiharness.core.json.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ToolTest {

    private static final JsonObject SYMBOL_SCHEMA = JsonObject.builder()
            .put("type", "object")
            .put(
                    "properties",
                    JsonObject.builder()
                            .put(
                                    "symbol",
                                    JsonObject.builder().put("type", "string").build())
                            .build())
            .put("required", JsonArray.of(Json.of("symbol")))
            .build();

    /** A tool as later blocks write them: a spec, and a method that answers from its arguments. */
    private static Tool echo(String name) {
        ToolSpec spec = new ToolSpec(name, "Repeats the symbol it is given.", SYMBOL_SCHEMA);
        return new Tool() {
            @Override
            public ToolSpec spec() {
                return spec;
            }

            @Override
            public ToolResult execute(JsonObject arguments) {
                return arguments
                        .get("symbol")
                        .map(ToolResult::success)
                        .orElseGet(() -> ToolResult.failure("no symbol"));
            }
        };
    }

    @Test
    void a_tool_answers_with_an_observation_for_the_model() {
        ToolResult result =
                echo("echo").execute(JsonObject.builder().put("symbol", "KO").build());

        assertThat(result).isEqualTo(ToolResult.success(Json.of("KO")));
        assertThat(result.observation()).isEqualTo("\"KO\"");
    }

    @Test
    void a_failure_reaches_the_model_as_a_json_error() {
        assertThat(ToolResult.failure("No data for \"XYZ\"").observation())
                .isEqualTo("{\"error\":\"No data for \\\"XYZ\\\"\"}");
        assertThatThrownBy(() -> ToolResult.failure(" ")).hasMessage("A tool failure needs a message");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "get quote",
                "get.quote",
                "a-name-that-is-far-too-long-for-the-gateway-contract-which-allows-64"
            })
    void tool_names_follow_the_contract(String name) {
        assertThatThrownBy(() -> new ToolSpec(name, "Does something.", SYMBOL_SCHEMA))
                .hasMessageContaining("A tool name is 1 to 64 letters");
    }

    @Test
    void a_description_is_required_and_bounded() {
        assertThatThrownBy(() -> new ToolSpec("t", " ", SYMBOL_SCHEMA)).hasMessageContaining("description");
        assertThatThrownBy(() -> new ToolSpec("t", "x".repeat(2001), SYMBOL_SCHEMA))
                .hasMessageContaining("description");
    }

    @Test
    void the_parameters_schema_must_describe_an_object() {
        JsonObject arraySchema = JsonObject.builder().put("type", "array").build();

        assertThatThrownBy(() -> new ToolSpec("t", "Does something.", arraySchema))
                .hasMessageContaining("must describe an object");
        assertThatThrownBy(() -> new ToolSpec("t", "Does something.", JsonObject.empty()))
                .hasMessageContaining("must describe an object");
    }

    @Test
    void a_toolbox_finds_tools_by_name_and_keeps_their_order() {
        Toolbox toolbox = Toolbox.of(echo("b_tool"), echo("a_tool"));

        assertThat(toolbox.specs()).extracting(ToolSpec::name).containsExactly("b_tool", "a_tool");
        assertThat(toolbox.find("a_tool")).isPresent();
        assertThat(toolbox.find("missing")).isEmpty();
    }

    @Test
    void a_toolbox_rejects_two_tools_with_one_name() {
        assertThatThrownBy(() -> Toolbox.of(echo("echo"), echo("echo"))).hasMessage("Two tools are named 'echo'");
    }
}

package lab.aiharness.core.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import lab.aiharness.core.conversation.AssistantMessage;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.UserMessage;
import lab.aiharness.core.gateway.ModelGatewayException.Kind;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.json.JsonObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ModelGatewayTest {

    private static final ModelRequest REQUEST =
            new ModelRequest(null, List.of(new UserMessage("Price of KO?")), List.of(), ModelOptions.DEFAULTS);

    @Test
    void a_gateway_is_one_method_so_a_test_can_script_it_with_a_lambda() {
        ToolCall call = new ToolCall(
                "call_1", "get_quote", JsonObject.builder().put("symbol", "KO").build());
        ModelGateway scripted = request -> new ModelReply(
                "qwen3:8b", "", null, List.of(call), List.of(), FinishReason.TOOL_CALLS, new Usage(120, 18));

        ModelReply reply = scripted.chat(REQUEST);

        assertThat(reply.asMessage()).isEqualTo(new AssistantMessage("", List.of(call)));
        assertThat(reply.usage().totalTokens()).isEqualTo(138);
    }

    @Test
    void a_request_needs_a_message() {
        assertThatThrownBy(() -> new ModelRequest(null, List.of(), List.of(), ModelOptions.DEFAULTS))
                .hasMessage("A model request needs at least one message");
    }

    @ParameterizedTest
    @CsvSource(
            nullValues = "-",
            value = {"-1, -", "2.5, -", "-, 0"})
    void options_outside_the_contracts_ranges_are_rejected(Double temperature, Integer maxTokens) {
        assertThatThrownBy(() -> new ModelOptions(temperature, maxTokens, null, false))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void an_invalid_tool_call_carries_at_least_one_error() {
        assertThatThrownBy(() -> new InvalidToolCall("call_1", "get_quote", JsonObject.empty(), List.of()))
                .hasMessage("An invalid tool call has at least one error");
    }

    @Test
    void only_transient_failures_are_worth_retrying() {
        assertThat(List.of(Kind.values()).stream().filter(Kind::retryable))
                .containsExactly(Kind.MODEL_UNAVAILABLE, Kind.MODEL_TIMEOUT, Kind.GATEWAY_UNREACHABLE);
        assertThat(new ModelGatewayException(Kind.MODEL_TIMEOUT, "slow").kind()).isEqualTo(Kind.MODEL_TIMEOUT);
    }
}

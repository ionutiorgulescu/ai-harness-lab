package lab.aiharness.core.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import lab.aiharness.core.json.JsonObject;
import org.junit.jupiter.api.Test;

class ConversationTest {

    private static final ToolCall CALL = new ToolCall(
            "call_1", "get_quote", JsonObject.builder().put("symbol", "KO").build());

    @Test
    void every_message_kind_is_handled_by_one_exhaustive_switch() {
        List<Message> conversation = List.of(
                new SystemMessage("You are a research agent."),
                new UserMessage("Price of KO?"),
                new AssistantMessage("", List.of(CALL)),
                new ToolMessage("call_1", "{\"price\":61.2}"));

        // No default branch: adding a fifth kind would make this fail to compile.
        List<String> roles = conversation.stream()
                .map(message -> switch (message) {
                    case SystemMessage ignored -> "system";
                    case UserMessage ignored -> "user";
                    case AssistantMessage ignored -> "assistant";
                    case ToolMessage ignored -> "tool";
                })
                .toList();

        assertThat(roles).containsExactly("system", "user", "assistant", "tool");
    }

    @Test
    void an_assistant_message_keeps_its_own_copy_of_the_tool_calls() {
        List<ToolCall> calls = new ArrayList<>(List.of(CALL));
        AssistantMessage message = new AssistantMessage("", calls);

        calls.clear();

        assertThat(message.toolCalls()).containsExactly(CALL);
        assertThat(AssistantMessage.text("Done.").toolCalls()).isEmpty();
    }

    @Test
    void tool_calls_and_results_need_an_id() {
        assertThatThrownBy(() -> new ToolCall(" ", "get_quote", JsonObject.empty()))
                .hasMessage("A tool call needs an id");
        assertThatThrownBy(() -> new ToolMessage("", "{}"))
                .hasMessage("A tool message needs the id of the call it answers");
    }
}

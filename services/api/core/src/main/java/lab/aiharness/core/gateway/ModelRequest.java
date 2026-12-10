package lab.aiharness.core.gateway;

import java.util.List;
import lab.aiharness.core.conversation.Message;
import lab.aiharness.core.tool.ToolSpec;
import org.jspecify.annotations.Nullable;

/**
 * One model call: the whole conversation so far and the tools the model may call.
 *
 * @param model the model to use; null means the gateway's default
 */
public record ModelRequest(@Nullable String model, List<Message> messages, List<ToolSpec> tools, ModelOptions options) {

    public ModelRequest {
        messages = List.copyOf(messages);
        tools = List.copyOf(tools);
        if (messages.isEmpty()) {
            throw new IllegalArgumentException("A model request needs at least one message");
        }
    }
}

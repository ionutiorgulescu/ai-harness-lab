package lab.aiharness.app.runs;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import lab.aiharness.core.conversation.ToolCall;
import lab.aiharness.core.conversation.ToolMessage;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelReply.FinishReason;
import lab.aiharness.core.gateway.ModelReply.Usage;
import lab.aiharness.core.gateway.ModelRequest;
import lab.aiharness.core.json.JsonObject;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * A scripted model that works for any number of runs at once: it calls {@code list_tickers}, then
 * answers once it has seen the result. Every run takes three pieces: model, tool, model. Counts
 * its calls; {@link #before} lets a test block or fail a call.
 */
@TestConfiguration
class ToolThenAnswer {

    final AtomicInteger calls = new AtomicInteger();
    volatile Consumer<ModelRequest> before = request -> {};

    @Bean
    @Primary
    ModelGateway toolThenAnswer() {
        return request -> {
            before.accept(request);
            calls.incrementAndGet();
            boolean sawResult = request.messages().stream().anyMatch(ToolMessage.class::isInstance);
            return sawResult
                    ? new ModelReply(
                            "fake-model", "Done.", null, List.of(), List.of(), FinishReason.STOP, new Usage(90, 5))
                    : new ModelReply(
                            "fake-model",
                            "",
                            null,
                            List.of(new ToolCall(
                                    "call_1",
                                    "list_tickers",
                                    JsonObject.builder().build())),
                            List.of(),
                            FinishReason.TOOL_CALLS,
                            new Usage(80, 10));
        };
    }

    void reset() {
        calls.set(0);
        before = request -> {};
    }
}

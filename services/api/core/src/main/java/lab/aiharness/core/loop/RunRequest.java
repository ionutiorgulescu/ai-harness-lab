package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import lab.aiharness.core.gateway.ModelOptions;
import lab.aiharness.core.prompt.SystemPrompt;
import lab.aiharness.core.tool.Toolbox;
import org.jspecify.annotations.Nullable;

/**
 * What one run is asked to do.
 *
 * @param model the model to use; null means the gateway's default
 */
public record RunRequest(
        SystemPrompt prompt,
        String question,
        Toolbox toolbox,
        @Nullable String model,
        ModelOptions options) {

    public RunRequest {
        requireNonNull(prompt, "prompt");
        if (question.isBlank()) {
            throw new IllegalArgumentException("A run needs a question");
        }
        requireNonNull(toolbox, "toolbox");
        requireNonNull(options, "options");
    }

    /** The research prompt, the gateway's default model and default options. */
    public static RunRequest of(String question, Toolbox toolbox) {
        return new RunRequest(SystemPrompt.researchAgent(), question, toolbox, null, ModelOptions.DEFAULTS);
    }
}

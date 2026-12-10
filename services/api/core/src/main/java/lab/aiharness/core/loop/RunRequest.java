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
 * @param runId the run's id where it is stored, the start of each tool call's idempotency key;
 *     null for a run that isn't stored
 */
public record RunRequest(
        SystemPrompt prompt,
        String question,
        Toolbox toolbox,
        @Nullable String model,
        ModelOptions options,
        @Nullable String runId) {

    public RunRequest {
        requireNonNull(prompt, "prompt");
        if (!prompt.placeholders().isEmpty()) {
            throw new IllegalArgumentException(
                    "Prompt " + prompt.id() + " still has placeholders " + prompt.placeholders() + ": fill them first");
        }
        if (question.isBlank()) {
            throw new IllegalArgumentException("A run needs a question");
        }
        requireNonNull(toolbox, "toolbox");
        requireNonNull(options, "options");
        if (runId != null && runId.isBlank()) {
            throw new IllegalArgumentException("A run id can't be blank");
        }
    }

    /** The same request for a stored run, so its tool calls get keys that include the run's id. */
    public RunRequest forRun(String id) {
        return new RunRequest(prompt, question, toolbox, model, options, id);
    }

    /** A tool call's idempotency key: the run's id and the model's call id. */
    String idempotencyKey(String callId) {
        return runId == null ? callId : runId + ":" + callId;
    }

    /** The gateway's default model and default options. */
    public static RunRequest of(SystemPrompt prompt, String question, Toolbox toolbox) {
        return new RunRequest(prompt, question, toolbox, null, ModelOptions.DEFAULTS, null);
    }
}

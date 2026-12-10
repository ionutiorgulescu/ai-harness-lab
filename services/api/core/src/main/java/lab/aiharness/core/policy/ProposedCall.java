package lab.aiharness.core.policy;

import static java.util.Objects.requireNonNull;

import java.util.List;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.tool.SideEffect;

/**
 * A tool call the model asked for, with what the policy needs to judge it.
 *
 * @param tool the tool's name
 * @param arguments the call's arguments, already valid for the tool's schema
 * @param effect what the tool changes
 * @param earlier the run's calls before this one, in order
 */
public record ProposedCall(String tool, JsonObject arguments, SideEffect effect, List<EarlierCall> earlier) {

    public ProposedCall {
        requireNonNull(tool, "tool");
        requireNonNull(arguments, "arguments");
        requireNonNull(effect, "effect");
        earlier = List.copyOf(earlier);
    }

    /**
     * A call made earlier in the run.
     *
     * @param ran whether it ran (a refused or invalid call didn't)
     */
    public record EarlierCall(String tool, SideEffect effect, boolean ran) {}

    /** Calls with side effects that ran earlier in the run. */
    public long writesSoFar() {
        return earlier.stream()
                .filter(call -> call.ran() && call.effect() != SideEffect.NONE)
                .count();
    }
}

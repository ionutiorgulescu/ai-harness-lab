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
 * @param approved a person has approved this call: rules asking for approval are satisfied, rules
 *     that refuse still refuse
 */
public record ProposedCall(
        String tool, JsonObject arguments, SideEffect effect, List<EarlierCall> earlier, boolean approved) {

    public ProposedCall {
        requireNonNull(tool, "tool");
        requireNonNull(arguments, "arguments");
        requireNonNull(effect, "effect");
        earlier = List.copyOf(earlier);
    }

    /** A call no one has approved yet. */
    public ProposedCall(String tool, JsonObject arguments, SideEffect effect, List<EarlierCall> earlier) {
        this(tool, arguments, effect, earlier, false);
    }

    /**
     * A call made earlier in the run.
     *
     * @param ran whether it ran (a refused or invalid call didn't)
     * @param untrustedOutput its tool's result is third-party text (see {@code ToolSpec})
     */
    public record EarlierCall(String tool, SideEffect effect, boolean ran, boolean untrustedOutput) {

        /** A call whose result is our own data. */
        public EarlierCall(String tool, SideEffect effect, boolean ran) {
            this(tool, effect, ran, false);
        }

        /** The model has read third-party text from this call. */
        public boolean readUntrusted() {
            return ran && untrustedOutput;
        }
    }

    /** Calls with side effects that ran earlier in the run. */
    public long writesSoFar() {
        return earlier.stream()
                .filter(call -> call.ran() && call.effect() != SideEffect.NONE)
                .count();
    }
}

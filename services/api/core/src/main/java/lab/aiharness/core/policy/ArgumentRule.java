package lab.aiharness.core.policy;

import static java.util.Objects.requireNonNull;

import java.util.Optional;
import java.util.function.Function;
import lab.aiharness.core.json.JsonObject;

/**
 * A check of one tool's arguments, beyond what its schema can say: e.g. the symbol is one we
 * have, the quantity is within a limit. Applies only to calls of {@code tool}.
 *
 * @param name the rule's name, for the audit
 * @param problem the reason to refuse these arguments, or empty if they are fine
 */
public record ArgumentRule(String name, String tool, Function<JsonObject, Optional<String>> problem) implements Rule {

    public ArgumentRule {
        requireNonNull(name, "name");
        requireNonNull(tool, "tool");
        requireNonNull(problem, "problem");
    }

    @Override
    public Optional<Decision> check(ProposedCall call) {
        if (!call.tool().equals(tool)) {
            return Optional.empty();
        }
        return problem.apply(call.arguments()).<Decision>map(reason -> new Decision.Deny(name, reason));
    }
}

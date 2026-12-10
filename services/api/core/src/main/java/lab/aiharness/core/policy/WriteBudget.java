package lab.aiharness.core.policy;

import java.util.Optional;

/**
 * At most {@code max} calls with side effects per run: a model stuck in a loop, or steered by text
 * it read, can't make an unbounded number of changes.
 */
public record WriteBudget(int max) implements Rule {

    public static final String NAME = "write-budget";

    public WriteBudget {
        if (max < 0) {
            throw new IllegalArgumentException("max can't be negative; got " + max);
        }
    }

    @Override
    public Optional<Decision.Deny> check(ProposedCall call) {
        if (call.writesSoFar() < max) {
            return Optional.empty();
        }
        String changes = max == 1 ? "1 change" : max + " changes";
        return Optional.of(
                new Decision.Deny(NAME, "This run has already made " + changes + ", the most one run may make"));
    }
}

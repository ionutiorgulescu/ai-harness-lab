package lab.aiharness.core.policy;

import static java.util.Objects.requireNonNull;

import java.util.List;
import java.util.Optional;
import lab.aiharness.core.tool.SideEffect;

/**
 * Decides, before each tool call runs, whether it may. A call that changes nothing is always
 * allowed; any other goes through the rules in order, and the first that refuses it wins. Plain
 * Java: the app builds it from its settings.
 */
public final class Policy {

    /** Allows every call: for runs and tests with no side effects to guard. */
    public static final Policy ALLOW_ALL = new Policy(List.of());

    private final List<Rule> rules;

    public Policy(List<Rule> rules) {
        this.rules = List.copyOf(requireNonNull(rules, "rules"));
    }

    public Decision decide(ProposedCall call) {
        if (call.effect() == SideEffect.NONE) {
            return Decision.ALLOW;
        }
        return rules.stream()
                .map(rule -> rule.check(call))
                .flatMap(Optional::stream)
                .<Decision>map(deny -> deny)
                .findFirst()
                .orElse(Decision.ALLOW);
    }
}

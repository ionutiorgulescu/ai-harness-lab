package lab.aiharness.core.policy;

import static java.util.Objects.requireNonNull;

import java.util.List;
import java.util.Optional;
import lab.aiharness.core.tool.SideEffect;

/**
 * Decides, before each tool call runs, whether it may. A call that changes nothing is always
 * allowed; any other goes through the rules. A refusal wins over a request for approval, so a
 * person can't approve a call past a hard limit; among refusals, the first rule's wins. A call
 * a rule wants approved waits for a person, unless one has approved it. Plain Java: the app builds
 * it from its settings.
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
        List<Decision> said = rules.stream()
                .map(rule -> rule.check(call))
                .flatMap(Optional::stream)
                .toList();
        Optional<Decision> refused =
                said.stream().filter(Decision.Deny.class::isInstance).findFirst();
        if (refused.isPresent()) {
            return refused.get();
        }
        if (call.approved()) {
            return Decision.ALLOW;
        }
        return said.stream()
                .filter(Decision.NeedsApproval.class::isInstance)
                .findFirst()
                .orElse(Decision.ALLOW);
    }
}

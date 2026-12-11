package lab.aiharness.core.policy;

import java.util.Optional;
import lab.aiharness.core.tool.SideEffect;

/** Every call that moves money, even paper money, waits for a person to approve it. */
public record MoneyNeedsApproval() implements Rule {

    public static final String NAME = "money-needs-approval";

    @Override
    public Optional<Decision> check(ProposedCall call) {
        if (call.effect() != SideEffect.MONEY) {
            return Optional.empty();
        }
        return Optional.of(new Decision.NeedsApproval(NAME, "It moves money (paper money): a person decides"));
    }
}

package lab.aiharness.core.policy;

import java.util.Optional;

/**
 * One check of the policy: a {@link Decision.Deny} or a {@link Decision.NeedsApproval} for the
 * call, or nothing to say about it.
 */
@FunctionalInterface
public interface Rule {

    Optional<Decision> check(ProposedCall call);
}

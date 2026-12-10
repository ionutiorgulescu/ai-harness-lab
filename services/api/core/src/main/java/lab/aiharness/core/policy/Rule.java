package lab.aiharness.core.policy;

import java.util.Optional;

/** One check of the policy: a reason to refuse the call, or none. */
@FunctionalInterface
public interface Rule {

    Optional<Decision.Deny> check(ProposedCall call);
}

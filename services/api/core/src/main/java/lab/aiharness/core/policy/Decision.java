package lab.aiharness.core.policy;

import static java.util.Objects.requireNonNull;

/** What the policy decided about one tool call. */
public sealed interface Decision {

    Allow ALLOW = new Allow();

    /** The call runs. */
    record Allow() implements Decision {}

    /**
     * The call doesn't run; the model is told {@code reason} and can change its plan.
     *
     * @param rule the rule that refused it, for the audit (e.g. {@code write-budget})
     */
    record Deny(String rule, String reason) implements Decision {
        public Deny {
            requireNonNull(rule, "rule");
            requireNonNull(reason, "reason");
        }
    }

    /**
     * The call waits for a person: the run pauses until someone approves or denies it.
     *
     * @param rule the rule that asks for approval, for the audit
     * @param reason why, as the person deciding will read it
     */
    record NeedsApproval(String rule, String reason) implements Decision {
        public NeedsApproval {
            requireNonNull(rule, "rule");
            requireNonNull(reason, "reason");
        }
    }
}

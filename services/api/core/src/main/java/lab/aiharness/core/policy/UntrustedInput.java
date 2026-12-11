package lab.aiharness.core.policy;

import java.util.Optional;
import lab.aiharness.core.policy.ProposedCall.EarlierCall;

/**
 * Once a run has read untrusted text (a news headline, say), every call that changes something
 * waits for a person, even one that normally runs on its own. The text may carry instructions
 * from a stranger (prompt injection), and whether the model followed them is not something code
 * can tell; a person can. This holds whatever the model was told or decided: it is the "Agents
 * Rule of Two" (untrusted input and a change of state need a human in the loop).
 */
public record UntrustedInput() implements Rule {

    public static final String NAME = "untrusted-input";

    @Override
    public Optional<Decision> check(ProposedCall call) {
        return call.earlier().stream()
                .filter(EarlierCall::readUntrusted)
                .findFirst()
                .map(read -> new Decision.NeedsApproval(
                        NAME, "This run read untrusted text (" + read.tool() + ") before this call: a person decides"));
    }
}

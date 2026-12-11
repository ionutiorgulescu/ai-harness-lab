package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import java.time.Instant;
import lab.aiharness.core.json.JsonObject;
import org.jspecify.annotations.Nullable;

/**
 * A tool call the policy sent to a person, and what they decided. While {@link #verdict} is
 * null the run waits; once a person decides, the next piece runs or refuses the call.
 *
 * @param callId the model's id for the call
 * @param arguments the call's arguments, as the person deciding should see them
 * @param rule the policy rule that asked for approval
 * @param reason why, in words
 * @param requestedAt when the run paused for it
 * @param verdict the person's decision; null while the run waits
 * @param note what the person added, if anything; the model reads it when the call is denied
 */
public record PendingApproval(
        String callId,
        String tool,
        JsonObject arguments,
        String rule,
        String reason,
        Instant requestedAt,
        @Nullable Verdict verdict,
        @Nullable String note) {

    public enum Verdict {
        APPROVED,
        DENIED
    }

    public PendingApproval {
        requireNonNull(callId, "callId");
        requireNonNull(tool, "tool");
        requireNonNull(arguments, "arguments");
        requireNonNull(rule, "rule");
        requireNonNull(reason, "reason");
        requireNonNull(requestedAt, "requestedAt");
        if (verdict == null && note != null) {
            throw new IllegalArgumentException("A note comes with a decision");
        }
    }

    public boolean waiting() {
        return verdict == null;
    }

    PendingApproval decided(Verdict verdict, @Nullable String note) {
        return new PendingApproval(callId, tool, arguments, rule, reason, requestedAt, verdict, note);
    }
}

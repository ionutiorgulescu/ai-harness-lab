package lab.aiharness.app.runs;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.jspecify.annotations.Nullable;

/**
 * A person's decision on a paused run's tool call. The note arrives trimmed, and a blank one
 * as none: the record's constructor does it, as {@code @Transform} would on a NestJS DTO.
 */
record ApprovalRequest(
        @NotNull Verdict decision,
        @Nullable @Size(max = 500) String note) {

    ApprovalRequest {
        note = note == null || note.isBlank() ? null : note.strip();
    }

    boolean approved() {
        return decision == Verdict.APPROVE;
    }

    enum Verdict {
        @JsonProperty("approve")
        APPROVE,
        @JsonProperty("deny")
        DENY
    }
}

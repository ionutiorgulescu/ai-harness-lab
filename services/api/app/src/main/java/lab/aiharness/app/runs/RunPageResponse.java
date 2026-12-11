package lab.aiharness.app.runs;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.List;
import lab.aiharness.app.runs.RunService.RunPage;
import lab.aiharness.app.runs.RunStore.StoredRun;
import lab.aiharness.core.gateway.ModelReply.Usage;
import org.jspecify.annotations.Nullable;

/**
 * A page of the runs list (contracts/api.openapi.yaml, {@code RunPage}): short summaries, newest
 * first, and the cursor for the next page, if there is one.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
record RunPageResponse(List<Summary> items, @Nullable String next) {

    /** A run in the list ({@code RunSummary}): enough to find it, not its steps or answer. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Summary(
            String id,
            String question,
            String status,
            int steps,
            int tokens,
            Instant createdAt,
            @Nullable Instant finishedAt) {

        static Summary of(StoredRun run) {
            Usage usage = run.state().usage();
            return new Summary(
                    run.id().toString(),
                    run.question(),
                    run.status().value(),
                    RunEvents.stepsOf(run.state()).size(),
                    usage.promptTokens() + usage.completionTokens(),
                    run.createdAt(),
                    run.finishedAt());
        }
    }

    static RunPageResponse of(RunPage page) {
        RunCursor next = page.next();
        return new RunPageResponse(
                page.runs().stream().map(Summary::of).toList(), next == null ? null : next.encoded());
    }
}

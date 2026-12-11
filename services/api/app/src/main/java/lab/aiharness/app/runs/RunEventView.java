package lab.aiharness.app.runs;

import java.time.Instant;
import java.util.Map;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.app.runs.RunStore.RunEvent;
import org.jspecify.annotations.Nullable;

/**
 * One event on the wire ({@code RunEvent} in contracts/api.openapi.yaml): its place in the run's
 * history, its type, its figures, and when it happened. The same shape in {@code GET
 * /runs/{id}/events} and in each message of the live stream.
 */
record RunEventView(int seq, String type, Map<String, @Nullable Object> data, Instant createdAt) {

    static RunEventView of(RunEvent event) {
        return new RunEventView(event.seq(), event.type(), JsonValues.toWireObject(event.data()), event.createdAt());
    }
}

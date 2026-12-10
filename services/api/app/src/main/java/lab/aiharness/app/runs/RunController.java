package lab.aiharness.app.runs;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.app.runs.RunService.Submitted;
import lab.aiharness.app.runs.RunStore.StoredRun;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The research agent's runs. {@code POST /runs} asks a question and answers 202 at once, with the
 * queued run and its URL; a background worker does the work (ADR 0013). {@code GET /runs/{id}}
 * reads the run as it stands, {@code GET /runs/{id}/events} lists what happened, in order,
 * {@code GET /runs/{id}/events/stream} sends it as it happens, and {@code POST /runs/{id}/cancel}
 * stops it. A run that stops on a limit is not an error: its
 * status says {@code stopped} and why. Errors are problem responses (RFC 9457): 400 for an
 * invalid question or id, 404 for an unknown run, 409 for cancelling a finished one, 422 for an
 * idempotency key sent again with a different question.
 */
@RestController
class RunController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    private final RunService runs;
    private final RunEventStream stream;

    RunController(RunService runs, RunEventStream stream) {
        this.runs = runs;
        this.stream = stream;
    }

    /** The request body, validated like a NestJS DTO with class-validator. */
    record AskRequest(@NotBlank @Size(max = 2_000) String question) {}

    /** One event: its place in the run's history, its type, and its figures. */
    record EventView(int seq, String type, Map<String, @Nullable Object> data, Instant createdAt) {}

    /**
     * Queues a question. With an {@code Idempotency-Key} header, sending the same request again
     * (after a timeout, say) returns the run it started, with {@code Idempotent-Replayed: true},
     * instead of starting a second one; the same key with a different question is a 422.
     */
    @PostMapping("/runs")
    ResponseEntity<RunResponse> ask(
            @Valid @RequestBody AskRequest request,
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false)
                    @Nullable @Size(min = 1, max = 255) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String idempotencyKey) {
        return accepted(runs.submit(request.question().strip(), idempotencyKey));
    }

    /**
     * The run's events as they happen (Server-Sent Events). A client that reconnects sends the last
     * id it saw as {@code Last-Event-ID} and gets only what came after it. Closes after the run's
     * last event.
     */
    @GetMapping(path = "/runs/{id}/events/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter stream(
            @PathVariable UUID id,
            @RequestHeader(name = "Last-Event-ID", required = false) @Nullable Integer lastEventId) {
        stored(id);
        return stream.open(id, lastEventId == null ? 0 : Math.max(0, lastEventId));
    }

    @PostMapping("/runs/{id}/cancel")
    RunResponse cancel(@PathVariable UUID id) {
        return RunResponse.of(runs.cancel(id).orElseThrow(() -> notFound(id)));
    }

    @ExceptionHandler
    ProblemDetail finished(RunFinishedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail keyReused(IdempotencyKeyReusedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
    }

    @GetMapping("/runs/{id}")
    RunResponse get(@PathVariable UUID id) {
        return RunResponse.of(stored(id));
    }

    @GetMapping("/runs/{id}/events")
    List<EventView> events(@PathVariable UUID id) {
        stored(id); // an unknown run is a 404, not an empty list
        return runs.events(id).stream()
                .map(event -> new EventView(
                        event.seq(), event.type(), JsonValues.toWireObject(event.data()), event.createdAt()))
                .toList();
    }

    private StoredRun stored(UUID id) {
        return runs.find(id).orElseThrow(() -> notFound(id));
    }

    /** 202 with the run and its URL; a replayed request also says so, as Stripe does. */
    private static ResponseEntity<RunResponse> accepted(Submitted submitted) {
        StoredRun run = submitted.run();
        var response = ResponseEntity.accepted().location(URI.create("/runs/" + run.id()));
        if (submitted.replayed()) {
            response.header("Idempotent-Replayed", "true");
        }
        return response.body(RunResponse.of(run));
    }

    private static ErrorResponseException notFound(UUID id) {
        return problem(HttpStatus.NOT_FOUND, "No run with id " + id);
    }

    private static ErrorResponseException problem(HttpStatus status, String detail) {
        return new ErrorResponseException(status, ProblemDetail.forStatusAndDetail(status, detail), null);
    }
}

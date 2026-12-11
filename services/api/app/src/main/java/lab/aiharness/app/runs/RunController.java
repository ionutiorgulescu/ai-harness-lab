package lab.aiharness.app.runs;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import lab.aiharness.app.runs.RunService.Submitted;
import lab.aiharness.app.runs.RunStore.StoredRun;
import org.jspecify.annotations.Nullable;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * The research agent's runs. {@code GET /runs} lists them, newest first, a page at a time;
 * {@code POST /runs} asks a question and answers 202 at once, with the
 * queued run and its URL; a background worker does the work (ADR 0013). {@code GET /runs/{id}}
 * reads the run as it stands, {@code GET /runs/{id}/events} lists what happened, in order,
 * {@code GET /runs/{id}/events/stream} sends it as it happens, and {@code GET /runs/{id}/sources}
 * lists the outside sources it read, {@code POST /runs/{id}/cancel} stops it; {@code DELETE /runs/{id}} takes a finished run off the list. {@code POST /runs/{id}/approval} approves or denies the tool call a paused run waits
 * on. A run that stops on a limit is not an error: its
 * status says {@code stopped} and why. Errors are problem responses (RFC 9457): 400 for an
 * invalid question, id, page size or cursor, 404 for an unknown run, 409 for cancelling a finished one, hiding one still going, or deciding on a run that isn't waiting, 422 for an
 * idempotency key sent again with a different question.
 */
@RestController
class RunController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";

    /**
     * The body of {@code POST /runs}, validated like a NestJS DTO with class-validator. The
     * question arrives trimmed (validation runs after, so a blank one is still a 400).
     */
    record AskRequest(@NotBlank @Size(max = 2_000) String question) {

        AskRequest {
            question = question == null ? null : question.strip();
        }
    }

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

    private final RunService runs;
    private final RunEventStream stream;
    private final RunSources sources;

    RunController(RunService runs, RunEventStream stream, RunSources sources) {
        this.runs = runs;
        this.stream = stream;
        this.sources = sources;
    }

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
        return accepted(runs.submit(request.question(), idempotencyKey));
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

    /**
     * Approves or denies the call the run waits on, and queues the run again: 200 with the run.
     * Like the run's other changes, it is on record as an event, {@code approval.decided}.
     */
    @PostMapping("/runs/{id}/approval")
    RunResponse decide(@PathVariable UUID id, @Valid @RequestBody ApprovalRequest request) {
        return RunResponse.of(
                runs.decide(id, request.approved(), request.note()).orElseThrow(() -> notFound(id)));
    }

    /**
     * Takes a finished run off the runs list: 204. The run is hidden, not deleted; it can still be
     * read by its id, with {@code hiddenAt}. A run still going is a 409: cancel it first.
     */
    @DeleteMapping("/runs/{id}")
    ResponseEntity<Void> hide(@PathVariable UUID id) {
        return runs.hide(id)
                .map(hidden -> ResponseEntity.noContent().<Void>build())
                .orElseThrow(() -> notFound(id));
    }

    @ExceptionHandler
    ProblemDetail notFinished(RunService.NotFinishedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail notAwaiting(RunService.NotAwaitingApprovalException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail finished(RunService.FinishedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    }

    @ExceptionHandler
    ProblemDetail keyReused(RunService.KeyReusedException e) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.UNPROCESSABLE_CONTENT, e.getMessage());
    }

    /**
     * A page of runs, newest first. {@code limit} is checked like a DTO field; a {@code cursor}
     * that isn't one this service gave out fails its conversion ({@link CursorParam}). Both
     * are 400s before this method runs.
     */
    @GetMapping("/runs")
    RunPageResponse list(
            @RequestParam(defaultValue = "20") @Min(1) @Max(50) int limit,
            @RequestParam(required = false) @Nullable RunCursor cursor) {
        return RunPageResponse.of(runs.page(limit, cursor));
    }

    @GetMapping("/runs/{id}")
    RunResponse get(@PathVariable UUID id) {
        return RunResponse.of(stored(id));
    }

    /** The outside sources the run read, with links from the database, never from the model. */
    @GetMapping("/runs/{id}/sources")
    RunSources.Response sources(@PathVariable UUID id) {
        return sources.of(stored(id));
    }

    @GetMapping("/runs/{id}/events")
    List<RunEventView> events(@PathVariable UUID id) {
        stored(id); // an unknown run is a 404, not an empty list
        return runs.events(id).stream().map(RunEventView::of).toList();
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

    /**
     * Lets an endpoint take a {@link RunCursor} as a request parameter, like a NestJS pipe that
     * parses a query value: text that isn't a cursor fails the conversion, which Spring answers with
     * a 400 problem response before the endpoint runs.
     */
    @Component
    static class CursorParam implements Converter<String, RunCursor> {

        @Override
        public RunCursor convert(String source) {
            return RunCursor.decode(source);
        }
    }
}

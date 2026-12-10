package lab.aiharness.app.runs;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lab.aiharness.app.json.JsonValues;
import lab.aiharness.app.runs.RunStore.StoredRun;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * The research agent's runs. {@code POST /runs} asks a question; the response comes when the run
 * ends. A run that stops on a limit is still a 200: the request worked, and the response says
 * why the agent stopped. Every run is stored: {@code GET /runs/{id}} reads it back, and
 * {@code GET /runs/{id}/events} lists what happened, in order. Errors are problem responses
 * (RFC 9457): 400 for an invalid question or id, 404 for an unknown run.
 */
@RestController
class RunController {

    private final RunService runs;

    RunController(RunService runs) {
        this.runs = runs;
    }

    /** The request body, validated like a NestJS DTO with class-validator. */
    record AskRequest(@NotBlank @Size(max = 2_000) String question) {}

    /** One event: its place in the run's history, its type, and its figures. */
    record EventView(int seq, String type, Map<String, @Nullable Object> data, Instant createdAt) {}

    @PostMapping("/runs")
    RunResponse ask(@Valid @RequestBody AskRequest request) {
        return RunResponse.of(runs.ask(request.question().strip()));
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
        return runs.find(id).orElseThrow(() -> {
            ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "No run with id " + id);
            return new ErrorResponseException(HttpStatus.NOT_FOUND, problem, null);
        });
    }
}

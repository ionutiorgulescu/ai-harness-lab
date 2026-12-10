package lab.aiharness.app.runs;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code POST /runs}: ask the research agent a question. The response comes when the run ends.
 * A run that stops on a limit is still a 200: the request worked, and the response says why the
 * agent stopped. An invalid question is a 400 problem response (RFC 9457).
 */
@RestController
class RunController {

    private final RunService runs;

    RunController(RunService runs) {
        this.runs = runs;
    }

    /** The request body, validated like a NestJS DTO with class-validator. */
    record AskRequest(@NotBlank @Size(max = 2_000) String question) {}

    @PostMapping("/runs")
    RunResponse ask(@Valid @RequestBody AskRequest request) {
        return RunResponse.of(runs.ask(request.question().strip()));
    }
}

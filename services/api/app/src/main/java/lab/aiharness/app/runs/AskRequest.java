package lab.aiharness.app.runs;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * The body of {@code POST /runs}, validated like a NestJS DTO with class-validator. The question arrives
 * trimmed (validation runs after, so a blank one is still a 400).
 */
record AskRequest(@NotBlank @Size(max = 2_000) String question) {

    AskRequest {
        question = question == null ? null : question.strip();
    }
}

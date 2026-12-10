package lab.aiharness.app.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import lab.aiharness.core.loop.LoopLimits;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The agent loop's limits: {@code harness.agent.*} in application.yaml. A run stops when it hits
 * any of them (core's {@link LoopLimits}).
 *
 * @param maxSteps model calls per run
 * @param tokenBudget prompt plus completion tokens per run, over all its model calls
 * @param timeout how long one run may take in all
 * @param maxIdenticalCalls how often the model may repeat the same tool call with the same arguments
 */
@ConfigurationProperties("harness.agent")
@Validated
public record AgentProperties(
        @Min(1) @Max(50) int maxSteps,
        @Min(1_000) int tokenBudget,
        @NotNull @DurationMin(seconds = 1) Duration timeout,
        @Min(1) @Max(10) int maxIdenticalCalls) {

    public LoopLimits limits() {
        return new LoopLimits(maxSteps, tokenBudget, timeout, maxIdenticalCalls);
    }
}

package lab.aiharness.app.config;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMin;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The background workers that run the queued runs: {@code harness.worker.*} in application.yaml
 * (ADR 0013).
 *
 * @param enabled whether this process works on runs at all; off, runs only queue up
 * @param concurrency pieces worked on at once, each on its own virtual thread
 * @param pollInterval how long an idle worker waits before looking for a job again
 * @param lease how long a claimed job stays a worker's without a heartbeat; after a crash, the
 *     longest a run waits before another worker takes it
 * @param heartbeat how often a working worker extends its lease; well under {@code lease}
 * @param maxAttempts tries of one piece (failures or dead workers) before the run is failed
 * @param retryBackoff the wait before the second try; the third waits twice as long, and so on
 * @param shutdownGrace on shutdown, how long to let pieces in hand finish before leaving them
 *     to the lease
 */
@ConfigurationProperties("harness.worker")
@Validated
public record WorkerProperties(
        boolean enabled,
        @Min(1) @Max(32) int concurrency,
        @NotNull @DurationMin(millis = 10) Duration pollInterval,
        @NotNull @DurationMin(seconds = 1) Duration lease,
        @NotNull @DurationMin(millis = 100) Duration heartbeat,
        @Min(1) @Max(10) int maxAttempts,
        @NotNull Duration retryBackoff,
        @NotNull Duration shutdownGrace) {

    /** A heartbeat that came after the lease ran out would be too late. */
    @AssertTrue(message = "heartbeat must be at most a third of lease") boolean isHeartbeatWellInsideLease() {
        return heartbeat.multipliedBy(3).compareTo(lease) <= 0;
    }
}

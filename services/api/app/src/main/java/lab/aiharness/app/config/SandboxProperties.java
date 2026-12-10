package lab.aiharness.app.config;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.time.Duration;
import org.hibernate.validator.constraints.time.DurationMax;
import org.hibernate.validator.constraints.time.DurationMin;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The sandbox the agent's code runs in: {@code harness.sandbox.*} in application.yaml (ADR 0014).
 *
 * <p>Only limits are settings. The locks (no network, read-only filesystem, not root, no
 * privileges) are fixed in code, so no configuration can switch them off.
 *
 * @param dockerHost the Docker Engine to use, {@code unix:///path} or {@code tcp://host:port};
 *     empty or null finds it: {@code DOCKER_HOST}, then Docker Desktop's socket, then
 *     {@code /var/run/docker.sock}
 * @param image the sandbox image ({@code services/sandbox})
 * @param timeout wall-clock limit for one call; the container is killed when it runs out
 * @param memoryMb memory limit, with no swap on top
 * @param cpus CPU limit, in cores
 * @param pids limit on processes and threads (stops fork bombs)
 * @param workspaceMb size of the writable {@code /workspace}, held in memory
 * @param outputLimitBytes how much of stdout and of stderr is kept (each); the rest is cut
 */
@ConfigurationProperties("harness.sandbox")
@Validated
public record SandboxProperties(
        @Nullable @Pattern(regexp = "|(unix|tcp)://\\S+", message = "must be empty, unix:///path or tcp://host:port")
        String dockerHost,

        @NotBlank String image,

        @NotNull @DurationMin(seconds = 1) @DurationMax(minutes = 5)
        Duration timeout,

        @Min(64) @Max(8192) int memoryMb,
        @DecimalMin("0.1") @DecimalMax("8.0") double cpus,
        @Min(16) @Max(1024) int pids,
        @Min(1) @Max(1024) int workspaceMb,
        @Min(1024) @Max(1_048_576) int outputLimitBytes) {}

package lab.aiharness.app.sandbox;

import com.github.dockerjava.zerodep.ZerodepDockerHttpClient;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import lab.aiharness.app.config.SandboxProperties;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Wires the sandbox. Nothing connects to Docker at start-up: the service starts without Docker,
 * and a call reports "Docker is not reachable" if it is missing.
 */
@Configuration(proxyBeanMethods = false)
public class SandboxConfiguration {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    @Bean(destroyMethod = "close")
    DockerEngine dockerEngine(SandboxProperties properties) {
        return engine(properties);
    }

    @Bean
    SandboxData sandboxData(DockerEngine docker, SandboxFiles files, SandboxProperties properties) {
        return new SandboxData(docker, files, properties.image());
    }

    @Bean
    SandboxRunner sandboxRunner(DockerEngine docker, SandboxProperties properties, SandboxData data) {
        return new SandboxRunner(docker, properties, data);
    }

    /** Also used by the sandbox tests, which run without Spring. */
    static DockerEngine engine(SandboxProperties properties) {
        URI host = dockerHost(
                properties.dockerHost(), System.getenv("DOCKER_HOST"), Path.of(System.getProperty("user.home")));
        return new DockerEngine(new ZerodepDockerHttpClient.Builder()
                .dockerHost(host)
                .maxConnections(16)
                .connectionTimeout(CONNECT_TIMEOUT)
                // The longest call is the wait for a container, which the runner cuts off itself.
                .responseTimeout(properties.timeout().plusMinutes(1))
                .build());
    }

    /**
     * Where Docker listens: the setting, else {@code DOCKER_HOST}, else Docker Desktop's socket
     * in the home folder if it exists, else the standard {@code /var/run/docker.sock}.
     */
    static URI dockerHost(@Nullable String configured, @Nullable String environment, Path home) {
        if (configured != null && !configured.isBlank()) {
            return URI.create(configured);
        }
        if (environment != null && !environment.isBlank()) {
            return URI.create(environment);
        }
        Path desktop = home.resolve(".docker/run/docker.sock");
        return URI.create("unix://" + (Files.exists(desktop) ? desktop : Path.of("/var/run/docker.sock")));
    }
}

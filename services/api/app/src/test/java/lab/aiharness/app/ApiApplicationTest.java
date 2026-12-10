package lab.aiharness.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Starts the whole application on a random port and calls it over real HTTP. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ApiApplicationTest.ThreadProbe.class)
class ApiApplicationTest {

    private final HttpClient http = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        TestDatabase.register(registry);
    }

    @Test
    void health_is_up() throws Exception {
        HttpResponse<String> response = get("/actuator/health");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
        // Includes the database: health is DOWN if Postgres can't be reached.
        assertThat(get("/actuator/health/db").statusCode()).isEqualTo(404); // details stay hidden
    }

    @Test
    void liveness_and_readiness_probes_are_up() throws Exception {
        assertThat(get("/actuator/health/liveness").body()).contains("\"status\":\"UP\"");
        assertThat(get("/actuator/health/readiness").body()).contains("\"status\":\"UP\"");
    }

    @Test
    void every_other_actuator_endpoint_is_closed() throws Exception {
        // These would leak configuration, environment variables or a heap dump.
        for (String path :
                new String[] {"/actuator/env", "/actuator/configprops", "/actuator/heapdump", "/actuator/beans"}) {
            assertThat(get(path).statusCode()).as(path).isEqualTo(404);
        }
    }

    @Test
    void requests_run_on_virtual_threads() throws Exception {
        assertThat(get("/test/thread").body()).isEqualTo("virtual=true");
    }

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** Test-only endpoint that reports which kind of thread served the request. */
    @RestController
    static class ThreadProbe {
        @GetMapping("/test/thread")
        String thread() {
            return "virtual=" + Thread.currentThread().isVirtual();
        }
    }
}

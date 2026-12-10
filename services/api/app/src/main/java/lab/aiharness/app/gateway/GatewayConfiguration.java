package lab.aiharness.app.gateway;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.net.http.HttpClient;
import java.time.Duration;
import lab.aiharness.app.config.GatewayProperties;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.gateway.client.ApiClient;
import lab.aiharness.gateway.client.api.ChatApi;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the gateway adapter, like a NestJS module's {@code providers: [{ provide: ModelGateway,
 * useFactory: ... }]}: the rest of the app asks for {@link ModelGateway} and gets this.
 */
@Configuration(proxyBeanMethods = false)
public class GatewayConfiguration {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);

    @Bean
    ModelGateway modelGateway(GatewayProperties properties) {
        return new HttpModelGateway(
                chatApi(properties), properties.retries(), properties.retryBackoff(), HttpModelGateway.Sleeper.REAL);
    }

    static ChatApi chatApi(GatewayProperties properties) {
        // Our own mapper: unset optional fields are left out, never sent as null (the contract
        // rejects "max_tokens": null). Kept private so it can't change Spring's default mapper.
        JsonMapper mapper = JsonMapper.builder()
                .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
                .build();
        // HTTP/1.1: the gateway (uvicorn) speaks nothing else, and the JDK client's default, an
        // HTTP/2 upgrade attempt on every plain-http call, only adds a round trip or a reset.
        HttpClient http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        JdkClientHttpRequestFactory requests = new JdkClientHttpRequestFactory(http);
        requests.setReadTimeout(properties.timeout());

        var restClient = ApiClient.buildRestClientBuilder(mapper)
                .requestFactory(requests)
                .build();
        ApiClient client = new ApiClient(restClient, mapper, ApiClient.createDefaultDateFormat());
        client.setBasePath(properties.baseUrl().replaceAll("/$", ""));
        return new ChatApi(client);
    }
}

package lab.aiharness.app;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * {@code contracts/api.openapi.yaml}, as a check on real responses: the path, method and status
 * must be in the contract, the content type must be the one it declares, and the body must match
 * its schema. Tests run every response through {@link #check}, so the contract and the controller
 * can't drift apart unnoticed (ADR 0010). Like Schemathesis on the Python side, but driven by the
 * tests' own requests.
 */
public final class ApiContract {

    private static final String ID = "urn:harness-lab:api:v1";
    private static final ApiContract INSTANCE = new ApiContract();

    private final JsonNode spec;
    private final SchemaRegistry schemas;

    private ApiContract() {
        try (InputStream in = Objects.requireNonNull(
                ApiContract.class.getResourceAsStream("/contracts/api.openapi.yaml"),
                "contracts/api.openapi.yaml is not on the test classpath")) {
            spec = YAMLMapper.builder().build().readTree(in);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String json = JsonMapper.builder().build().writeValueAsString(spec);
        schemas =
                SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, b -> b.schemas(Map.of(ID, json)));
    }

    /** Fails if {@code response} to {@code method} on its URL is not what the contract promises. */
    public static <T> HttpResponse<T> check(String method, HttpResponse<T> response) {
        INSTANCE.verify(method, response);
        return response;
    }

    private void verify(String method, HttpResponse<?> response) {
        String path = response.uri().getPath();
        int status = response.statusCode();
        String where = method + " " + path + " → " + status;

        JsonNode operation = operation(path).get(method.toLowerCase(Locale.ROOT));
        if (operation == null) {
            throw new AssertionError(where + ": the contract has no " + method + " for this path");
        }
        JsonNode declared = operation.path("responses").get(Integer.toString(status));
        if (declared == null) {
            throw new AssertionError(where + ": the contract doesn't list this status");
        }
        declared = resolve(declared);

        String contentType = response.headers()
                .firstValue("content-type")
                .map(value -> value.replaceFirst(";.*", "").strip())
                .orElse(null);
        JsonNode content = declared.path("content");
        if (contentType == null || content.isEmpty()) {
            if (!content.isEmpty() || contentType != null) {
                throw new AssertionError(
                        where + ": content type " + contentType + ", but the contract says " + content.propertyNames());
            }
            return;
        }
        JsonNode media = content.get(contentType);
        if (media == null) {
            throw new AssertionError(
                    where + ": content type " + contentType + " is not one of " + content.propertyNames());
        }
        if (!contentType.endsWith("json")) {
            return; // the event stream is described in prose; its events are checked via /events
        }
        String ref = media.path("schema").path("$ref").asString(null);
        if (ref == null) {
            throw new AssertionError(where + ": response schemas in the contract are $refs, so they can be checked");
        }
        Object body = response.body();
        List<Error> errors =
                schemas.getSchema(SchemaLocation.of(ID + ref)).validate(String.valueOf(body), InputFormat.JSON);
        if (!errors.isEmpty()) {
            throw new AssertionError(where + " doesn't match " + ref + ":\n  "
                    + String.join("\n  ", errors.stream().map(Error::toString).toList()) + "\nBody: " + body);
        }
    }

    /** The path item whose template ({@code /runs/{id}}) matches the request's path. */
    private JsonNode operation(String path) {
        for (Map.Entry<String, JsonNode> entry : spec.path("paths").properties()) {
            String regex = Pattern.quote(entry.getKey()).replaceAll("\\{[^}]+}", "\\\\E[^/]+\\\\Q");
            if (path.matches(regex)) {
                return entry.getValue();
            }
        }
        throw new AssertionError(path + " is not in the contract");
    }

    /** A {@code #/components/responses/...} reference, followed. */
    private JsonNode resolve(JsonNode node) {
        @Nullable String ref = node.path("$ref").asString(null);
        return ref == null ? node : spec.at(ref.substring(1));
    }
}

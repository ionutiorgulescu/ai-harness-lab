package lab.aiharness.app.gateway;

import static java.util.Objects.requireNonNull;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Map;
import lab.aiharness.core.gateway.ModelGateway;
import lab.aiharness.core.gateway.ModelGatewayException;
import lab.aiharness.core.gateway.ModelGatewayException.Kind;
import lab.aiharness.core.gateway.ModelReply;
import lab.aiharness.core.gateway.ModelRequest;
import lab.aiharness.gateway.client.api.ChatApi;
import lab.aiharness.gateway.client.model.Problem;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/**
 * Core's {@link ModelGateway} over the Python gateway's HTTP API ({@code POST /v1/chat}).
 *
 * <p>Every failure becomes a {@link ModelGatewayException} whose kind comes from the problem
 * response's {@code type} (RFC 9457), or from the network error. Failures that come back quickly
 * (gateway or model unavailable) are retried with a doubling wait; nothing else is.
 */
public final class HttpModelGateway implements ModelGateway {

    private static final Logger log = LoggerFactory.getLogger(HttpModelGateway.class);

    private static final String PROBLEM_PREFIX = "urn:ai-gateway:problem:";

    /** The contract's problem types; anything else is treated by its HTTP status. */
    private static final Map<String, Kind> PROBLEM_KINDS = Map.of(
            "model-not-found", Kind.MODEL_NOT_FOUND,
            "model-unavailable", Kind.MODEL_UNAVAILABLE,
            "model-timeout", Kind.MODEL_TIMEOUT,
            "model-error", Kind.MODEL_ERROR,
            "context-overflow", Kind.CONTEXT_OVERFLOW,
            "invalid-request", Kind.INVALID_REQUEST,
            "token-counting-unsupported", Kind.INVALID_REQUEST);

    private final ChatApi chat;
    private final int retries;
    private final Duration retryBackoff;
    private final Sleeper sleeper;

    public HttpModelGateway(ChatApi chat, int retries, Duration retryBackoff, Sleeper sleeper) {
        this.chat = requireNonNull(chat, "chat");
        if (retries < 0) {
            throw new IllegalArgumentException("retries can't be negative");
        }
        this.retries = retries;
        this.retryBackoff = requireNonNull(retryBackoff, "retryBackoff");
        this.sleeper = requireNonNull(sleeper, "sleeper");
    }

    @Override
    public ModelReply chat(ModelRequest request) {
        var wireRequest = WireMapping.toWire(request);
        Duration wait = retryBackoff;
        for (int attempt = 1; ; attempt++) {
            try {
                return WireMapping.fromWire(chat.chat(wireRequest, null, null));
            } catch (RestClientException e) {
                ModelGatewayException failure = translate(e);
                if (!failure.kind().retryable() || attempt > retries) {
                    throw failure;
                }
                log.warn("Model gateway call failed ({}), retrying in {} ms", failure.kind(), wait.toMillis());
                sleeper.sleep(wait);
                wait = wait.multipliedBy(2);
            }
        }
    }

    private static ModelGatewayException translate(RestClientException e) {
        if (e instanceof RestClientResponseException response) {
            return fromProblem(response);
        }
        if (e instanceof ResourceAccessException && isTimeout(e)) {
            return new ModelGatewayException(Kind.MODEL_TIMEOUT, "No reply from the model gateway in time", e);
        }
        if (e instanceof ResourceAccessException) {
            return new ModelGatewayException(Kind.GATEWAY_UNREACHABLE, "Can't reach the model gateway", e);
        }
        return new ModelGatewayException(Kind.MODEL_ERROR, "Unreadable reply from the model gateway", e);
    }

    private static ModelGatewayException fromProblem(RestClientResponseException e) {
        Problem problem = readProblem(e);
        String type = problem == null ? null : problem.getType();
        Kind kind = type != null && type.startsWith(PROBLEM_PREFIX)
                ? PROBLEM_KINDS.getOrDefault(type.substring(PROBLEM_PREFIX.length()), byStatus(e))
                : byStatus(e);
        String message = problem == null || problem.getTitle() == null
                ? "HTTP " + e.getStatusCode().value()
                : problem.getTitle() + (problem.getDetail() == null ? "" : ": " + problem.getDetail());
        return new ModelGatewayException(kind, message, e);
    }

    private static @Nullable Problem readProblem(RestClientResponseException e) {
        try {
            return e.getResponseBodyAs(Problem.class);
        } catch (RuntimeException unreadable) {
            return null; // not a problem response (a proxy's HTML error page, say)
        }
    }

    private static Kind byStatus(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        if (status == 503 || status == 502) {
            return Kind.MODEL_UNAVAILABLE;
        }
        if (status == 504) {
            return Kind.MODEL_TIMEOUT;
        }
        return status >= 500 ? Kind.MODEL_ERROR : Kind.INVALID_REQUEST;
    }

    private static boolean isTimeout(Throwable e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof HttpTimeoutException || cause instanceof SocketTimeoutException) {
                return true;
            }
        }
        return false;
    }

    /** Waits between retries. Tests pass one that records the waits instead of sleeping. */
    @FunctionalInterface
    public interface Sleeper {
        void sleep(Duration duration);

        Sleeper REAL = duration -> {
            try {
                Thread.sleep(duration);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ModelGatewayException(Kind.GATEWAY_UNREACHABLE, "Interrupted while waiting to retry", e);
            }
        };
    }
}

package lab.aiharness.core.loop;

import static java.util.Objects.requireNonNull;

import java.time.Duration;

/**
 * When a run gives up. Every run stops: with an answer, or at the first limit it reaches.
 *
 * @param maxSteps most model calls in one run
 * @param tokenBudget most tokens (prompt plus reply, summed over every call) in one run
 * @param timeout longest a run may take; checked before each model call and each tool call
 * @param maxIdenticalCalls how often the same tool may be called with the same arguments
 */
public record LoopLimits(int maxSteps, int tokenBudget, Duration timeout, int maxIdenticalCalls) {

    public static final LoopLimits DEFAULTS = new LoopLimits(10, 60_000, Duration.ofMinutes(5), 2);

    public LoopLimits {
        if (maxSteps < 1) {
            throw new IllegalArgumentException("maxSteps must be at least 1; got " + maxSteps);
        }
        if (tokenBudget < 1) {
            throw new IllegalArgumentException("tokenBudget must be at least 1; got " + tokenBudget);
        }
        requireNonNull(timeout, "timeout");
        if (timeout.isNegative() || timeout.isZero()) {
            throw new IllegalArgumentException("timeout must be positive; got " + timeout);
        }
        if (maxIdenticalCalls < 1) {
            throw new IllegalArgumentException("maxIdenticalCalls must be at least 1; got " + maxIdenticalCalls);
        }
    }
}

package lab.aiharness.app.runs;

import java.util.Locale;
import java.util.Set;

/**
 * Where a run is: {@code queued → running → answered | stopped | failed | cancelled}. The last
 * four are final. The database checks the values; {@link #canBecome} checks the moves.
 */
public enum RunStatus {
    /** Waiting for a worker (block 4.1.3). */
    QUEUED,
    /** Being worked on, or between two pieces of work. */
    RUNNING,
    /** The model gave its final answer. */
    ANSWERED,
    /** The run ended without an answer: a limit, a model failure (the state says which). */
    STOPPED,
    /** A bug ended the run: an exception in our code, not something the model did. */
    FAILED,
    /** Someone cancelled it. */
    CANCELLED;

    public boolean isFinal() {
        return this != QUEUED && this != RUNNING;
    }

    public boolean canBecome(RunStatus next) {
        return switch (this) {
            case QUEUED -> Set.of(RUNNING, CANCELLED).contains(next);
            case RUNNING -> next != QUEUED;
            case ANSWERED, STOPPED, FAILED, CANCELLED -> false;
        };
    }

    /** The value in the database and in responses: {@code answered}. */
    public String value() {
        return name().toLowerCase(Locale.ROOT);
    }

    static RunStatus of(String value) {
        return valueOf(value.toUpperCase(Locale.ROOT));
    }
}

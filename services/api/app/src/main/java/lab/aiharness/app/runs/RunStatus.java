package lab.aiharness.app.runs;

import java.util.Locale;

/**
 * Where a run is: {@code queued → running → answered | stopped | failed | cancelled}. The last
 * four are final. A running run may pause, {@code awaiting_approval}, until a person decides on
 * one of its tool calls; it is then queued again. The database checks the values;
 * {@link #canBecome} checks the moves.
 */
public enum RunStatus {
    /** Waiting for a worker (block 4.1.3). */
    QUEUED,
    /** Being worked on, or between two pieces of work. */
    RUNNING,
    /** Paused: a tool call waits for a person to approve or deny it. No worker touches it. */
    AWAITING_APPROVAL,
    /** The model gave its final answer. */
    ANSWERED,
    /** The run ended without an answer: a limit, a model failure (the state says which). */
    STOPPED,
    /** A bug ended the run: an exception in our code, not something the model did. */
    FAILED,
    /** Someone cancelled it. */
    CANCELLED;

    public boolean isFinal() {
        return this != QUEUED && this != RUNNING && this != AWAITING_APPROVAL;
    }

    public boolean canBecome(RunStatus next) {
        return switch (this) {
            case QUEUED, RUNNING -> next != QUEUED; // a run's first piece can already finish it
            case AWAITING_APPROVAL -> next == QUEUED || next == CANCELLED;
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

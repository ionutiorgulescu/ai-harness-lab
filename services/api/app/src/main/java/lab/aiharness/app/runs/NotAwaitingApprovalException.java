package lab.aiharness.app.runs;

import lab.aiharness.app.runs.RunStore.StoredRun;

/** A decision was sent for a run that isn't waiting for one: a 409. */
public class NotAwaitingApprovalException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public NotAwaitingApprovalException(StoredRun run) {
        super("Run " + run.id() + " is " + run.status().value() + ", not waiting for an approval");
    }
}

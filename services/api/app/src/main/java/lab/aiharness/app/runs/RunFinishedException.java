package lab.aiharness.app.runs;

import lab.aiharness.app.runs.RunStore.StoredRun;

/** The run has already finished, so it can't be changed (cancelled, for one). */
public class RunFinishedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RunFinishedException(StoredRun run) {
        super("Run " + run.id() + " has already finished: it is " + run.status().value());
    }
}

package lab.aiharness.app.runs;

import lab.aiharness.app.runs.RunStore.StoredRun;

/** The run is still going (queued, running or waiting for a person), so it can't be hidden yet. */
public class RunNotFinishedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public RunNotFinishedException(StoredRun run) {
        super("Run " + run.id() + " is still " + run.status().value() + ": cancel it first");
    }
}

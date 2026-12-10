package lab.aiharness.app.runs;

import lab.aiharness.app.runs.RunQueue.Job;
import lab.aiharness.app.runs.RunStore.StoredRun;

/**
 * For tests with the background workers off: submits a question and does its pieces one after
 * another in the test's thread, through the same {@code RunService.work} the workers call.
 */
public final class RunDriver {

    private RunDriver() {}

    public static StoredRun runToEnd(RunService runs, String question) {
        StoredRun run = runs.submit(question);
        for (int piece = 1; piece <= 200; piece++) {
            runs.work(new Job(run.id(), 1), "test-driver");
            run = runs.find(run.id()).orElseThrow();
            if (run.status().isFinal()) {
                return run;
            }
        }
        throw new AssertionError("Run " + run.id() + " didn't finish in 200 pieces");
    }
}

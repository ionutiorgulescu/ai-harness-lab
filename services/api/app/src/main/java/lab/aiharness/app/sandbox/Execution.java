package lab.aiharness.app.sandbox;

import java.time.Duration;

/**
 * How one piece of code ran in the sandbox. Every way it can end is a value here, not an
 * exception: the agent is told what happened and can fix its code.
 *
 * @param exitCode the process's exit code: 0 is success; 137 means it was killed (timeout or
 *     memory)
 * @param stdout what it printed, cut to the output limit
 * @param stderr its errors (a Python traceback, for example), cut to the output limit
 * @param timedOut it ran out of time and was killed
 * @param outOfMemory it used more memory than its limit and was killed
 * @param truncated stdout or stderr was longer than the limit and was cut
 * @param elapsed wall-clock time from start to stop
 */
public record Execution(
        int exitCode,
        String stdout,
        String stderr,
        boolean timedOut,
        boolean outOfMemory,
        boolean truncated,
        Duration elapsed) {

    public boolean succeeded() {
        return exitCode == 0 && !timedOut && !outOfMemory;
    }
}

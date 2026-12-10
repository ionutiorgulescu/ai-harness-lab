package lab.aiharness.app.sandbox;

/**
 * Runs a piece of Python in isolation, like a NestJS injection token with one method: the
 * {@code run_python} tool depends on this, not on Docker, so its tests can use a fake.
 */
public interface PythonSandbox {

    /**
     * Runs {@code code} and reports how it went; the code's own failures are part of the result.
     *
     * @throws IllegalArgumentException if the code is blank, too long or contains a NUL character
     * @throws SandboxException if the sandbox itself fails (Docker unreachable, image missing)
     */
    Execution run(String code);
}

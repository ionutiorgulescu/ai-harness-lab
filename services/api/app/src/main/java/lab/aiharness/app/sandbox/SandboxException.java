package lab.aiharness.app.sandbox;

/**
 * The sandbox itself failed: Docker unreachable, image missing, a Docker call refused. Not the
 * code's own failure, which is a normal {@link Execution} with an exit code.
 */
public class SandboxException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public SandboxException(String message) {
        super(message);
    }

    public SandboxException(String message, Throwable cause) {
        super(message, cause);
    }
}

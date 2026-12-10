package lab.aiharness.app.runs;

import java.util.UUID;

/**
 * Someone else saved the run after it was loaded: saving would overwrite their work. Load it
 * again and redo the piece, or leave the run to whoever has it.
 */
public class StaleRunException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public StaleRunException(UUID id, int version) {
        super("Run " + id + " changed since version " + version + " was loaded");
    }
}

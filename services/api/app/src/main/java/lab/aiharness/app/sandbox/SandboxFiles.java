package lab.aiharness.app.sandbox;

import java.util.Map;
import java.util.Optional;

/**
 * The files every sandbox can read at {@code /data}. A port, like {@code ModelGateway}: the
 * sandbox asks for files and doesn't know where they come from (the market data implements it).
 */
public interface SandboxFiles {

    /**
     * Cheap to compute, and different whenever {@link #files()} would be. Empty when there is
     * nothing to provide.
     */
    Optional<String> fingerprint();

    /** Path under {@code /data} (relative, {@code /}-separated) to content. */
    Map<String, byte[]> files();
}

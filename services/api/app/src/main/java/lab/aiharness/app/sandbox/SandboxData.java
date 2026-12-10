package lab.aiharness.app.sandbox;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Keeps the sandbox's data in a Docker volume, mounted read-only at {@code /data} in every run.
 *
 * <p>The volume is named after a hash of its content, so a new version of the data goes into a
 * new volume: a sandbox running during a refresh keeps reading complete files, and the same data
 * is never copied twice. Older data volumes are removed once no container uses them.
 */
public class SandboxData {

    /** Every data volume carries this label. */
    public static final String LABEL = "lab.aiharness.sandbox.data";

    static final String VOLUME_PREFIX = "harness-sandbox-data-";

    /** Written last into a volume: its presence means the copy finished. */
    static final String COMPLETE = ".complete";

    private static final Logger log = LoggerFactory.getLogger(SandboxData.class);

    private final DockerEngine docker;
    private final SandboxFiles files;
    private final String image;

    private @Nullable String fingerprint;
    private @Nullable String volume;

    SandboxData(DockerEngine docker, SandboxFiles files, String image) {
        this.docker = docker;
        this.files = files;
        this.image = image;
    }

    /**
     * The volume holding the current data, created when the data has changed. Empty when there
     * is no data. When nothing has changed: one fingerprint query and one Docker call.
     */
    public synchronized Optional<String> volume() {
        Optional<String> current = files.fingerprint();
        if (current.isEmpty()) {
            return Optional.empty();
        }
        // Still there? A volume deleted outside the service (docker volume prune) would otherwise
        // be created again, empty, by the next mount.
        if (current.get().equals(fingerprint) && volume != null && docker.volumeExists(volume)) {
            return Optional.of(volume);
        }
        Map<String, byte[]> content = files.files();
        byte[] tar = Tar.of(content, COMPLETE);
        String name = VOLUME_PREFIX + sha256(tar).substring(0, 16);
        fill(name, tar);
        log.info("Sandbox data in volume {}: {} files, {} KB", name, content.size(), tar.length / 1024);
        fingerprint = current.get();
        volume = name;
        removeOlder(name);
        return Optional.of(name);
    }

    /**
     * Copies the archive into the volume, through a container that is never started: Docker can
     * copy files into a created container, and into the volumes it mounts. A volume that already
     * holds the marker is complete and left as it is.
     */
    private void fill(String name, byte[] tar) {
        docker.createVolume(name, Map.of(LABEL, "true"));
        String helper = docker.create(new DockerEngine.ContainerSpec(
                image,
                List.of("true"),
                Map.of(SandboxRunner.LABEL, "true"),
                64,
                0.1,
                16,
                Map.of(),
                List.of(new DockerEngine.Mount(name, SandboxRunner.DATA, false))));
        try {
            if (!docker.hasFile(helper, SandboxRunner.DATA + "/" + COMPLETE)) {
                docker.putArchive(helper, SandboxRunner.DATA, tar);
            }
        } finally {
            docker.remove(helper);
        }
    }

    private void removeOlder(String current) {
        for (String other : docker.volumesWithLabel(LABEL)) {
            if (!other.equals(current) && !docker.removeVolume(other)) {
                log.info("Sandbox data volume {} is still in use; removed on a later refresh", other);
            }
        }
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is part of every JDK", e);
        }
    }
}

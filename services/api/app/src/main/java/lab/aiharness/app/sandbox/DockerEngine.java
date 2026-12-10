package lab.aiharness.app.sandbox;

import com.github.dockerjava.transport.DockerHttpClient;
import com.github.dockerjava.transport.DockerHttpClient.Request;
import com.github.dockerjava.transport.DockerHttpClient.Response;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The few Docker Engine API calls the sandbox needs, over docker-java's transport (the Unix
 * socket). In NestJS terms: a small typed wrapper over the Docker REST API, like calling it with
 * {@code undici} on {@code /var/run/docker.sock}, instead of a full SDK.
 *
 * <p>The container's security settings are built here, in {@link #createBody}, and are not
 * parameters: a caller can choose limits, never switch a lock off.
 */
final class DockerEngine implements AutoCloseable {

    /** Docker 25 (2024): every field used here exists, and current engines still accept it. */
    static final String API = "/v1.44";

    /** The unprivileged user baked into the sandbox image. */
    static final String USER = "10001:10001";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final DockerHttpClient http;

    DockerEngine(DockerHttpClient http) {
        this.http = http;
    }

    /**
     * What to run and within which limits.
     *
     * @param command the process to start, e.g. {@code python -I -c <code>}
     * @param labels marks the container, so leftovers can be found and removed
     * @param tmpfs writable in-memory folders, path to size in MB (the rest is read-only)
     * @param mounts Docker volumes to mount
     */
    record ContainerSpec(
            String image,
            List<String> command,
            Map<String, String> labels,
            int memoryMb,
            double cpus,
            int pids,
            Map<String, Integer> tmpfs,
            List<Mount> mounts) {}

    /** A named Docker volume mounted at {@code target}. */
    record Mount(String volume, String target, boolean readOnly) {}

    /** What the container printed, cut to the limit. */
    record Output(String stdout, String stderr, boolean truncated) {}

    /** Creates a container (not started) and returns its id. */
    String create(ContainerSpec spec) {
        try (Response response = call("POST", "/containers/create", createBody(spec))) {
            if (response.getStatusCode() == 404) {
                throw new SandboxException("Sandbox image " + spec.image() + " not found: build it with"
                        + " `docker build -t " + spec.image() + " services/sandbox`");
            }
            return expect(response, "create a container", 201).path("Id").asString();
        }
    }

    void start(String id) {
        try (Response response = call("POST", "/containers/" + id + "/start", null)) {
            expect(response, "start the container", 204, 304);
        }
    }

    /** Blocks until the container stops, and returns its exit code. */
    int await(String id) {
        try (Response response = call("POST", "/containers/" + id + "/wait?condition=not-running", null)) {
            return expect(response, "wait for the container", 200)
                    .path("StatusCode")
                    .asInt();
        }
    }

    /** Stops the container at once (SIGKILL). A container that has already stopped is fine. */
    void kill(String id) {
        try (Response response = call("POST", "/containers/" + id + "/kill", null)) {
            expect(response, "kill the container", 204, 404, 409);
        }
    }

    /** Whether the kernel killed the container for using more memory than its limit. */
    boolean oomKilled(String id) {
        try (Response response = call("GET", "/containers/" + id + "/json", null)) {
            return expect(response, "inspect the container", 200)
                    .path("State")
                    .path("OOMKilled")
                    .asBoolean();
        }
    }

    /**
     * Connects to the container's output; call it before {@link #start}, so nothing is missed. The
     * response body streams stdout and stderr (see {@link #demultiplex}) until the container
     * stops. The caller closes it.
     */
    Response attach(String id) {
        Response response = call("POST", "/containers/" + id + "/attach?stream=1&stdout=1&stderr=1", null);
        if (response.getStatusCode() != 200) {
            try (response) {
                expect(response, "attach to the container", 200); // throws, with Docker's message
            }
        }
        return response;
    }

    /** Creates a named volume; one that already exists is left as it is. */
    void createVolume(String name, Map<String, String> labels) {
        try (Response response = call("POST", "/volumes/create", Map.of("Name", name, "Labels", labels))) {
            expect(response, "create volume " + name, 201);
        }
    }

    boolean volumeExists(String name) {
        try (Response response = call("GET", "/volumes/" + name, null)) {
            return expect(response, "inspect volume " + name, 200, 404).has("Name");
        }
    }

    /** Names of the volumes carrying a label. */
    List<String> volumesWithLabel(String label) {
        try (Response response = call("GET", "/volumes?filters=" + labelFilter(label), null)) {
            List<String> names = new ArrayList<>();
            expect(response, "list volumes", 200)
                    .path("Volumes")
                    .forEach(v -> names.add(v.path("Name").asString()));
            return names;
        }
    }

    /** Removes a volume; false if a container still uses it. */
    boolean removeVolume(String name) {
        try (Response response = call("DELETE", "/volumes/" + name, null)) {
            if (response.getStatusCode() == 409) {
                return false; // a container still mounts it
            }
            expect(response, "remove volume " + name, 204, 404);
            return true;
        }
    }

    /** Whether a file exists in a container, started or not. */
    boolean hasFile(String id, String path) {
        String query = URLEncoder.encode(path, StandardCharsets.UTF_8);
        try (Response response = call("GET", "/containers/" + id + "/archive?path=" + query, null)) {
            return response.getStatusCode() == 200;
        }
    }

    /** Extracts a tar archive into a folder of a container, started or not. */
    void putArchive(String id, String folder, byte[] tar) {
        String query = URLEncoder.encode(folder, StandardCharsets.UTF_8);
        try (Response response =
                call("PUT", "/containers/" + id + "/archive?path=" + query, tar, "application/x-tar")) {
            expect(response, "copy files into the container", 200);
        }
    }

    /** Removes the container and its anonymous volumes, stopping it first if needed. */
    void remove(String id) {
        try (Response response = call("DELETE", "/containers/" + id + "?force=1&v=1", null)) {
            expect(response, "remove the container", 204, 404);
        }
    }

    /** Ids of the containers carrying a label, running or not. */
    List<String> containersWithLabel(String label) {
        try (Response response = call("GET", "/containers/json?all=1&filters=" + labelFilter(label), null)) {
            List<String> ids = new ArrayList<>();
            expect(response, "list containers", 200)
                    .forEach(c -> ids.add(c.path("Id").asString()));
            return ids;
        }
    }

    @Override
    public void close() throws IOException {
        http.close();
    }

    /**
     * The container's configuration, in the Docker Engine API's own field names. Every lock from
     * ADR 0014 is here.
     */
    static Map<String, Object> createBody(ContainerSpec spec) {
        Map<String, String> tmpfs = new LinkedHashMap<>();
        spec.tmpfs().forEach((path, mb) -> tmpfs.put(path, "rw,size=" + mb + "m,uid=10001,gid=10001,mode=0700"));
        long memory = spec.memoryMb() * 1024L * 1024L;

        Map<String, Object> host = new LinkedHashMap<>();
        host.put("NetworkMode", "none"); // no network interface but loopback
        host.put("ReadonlyRootfs", true); // only the tmpfs folders below are writable
        host.put("Tmpfs", tmpfs);
        host.put("CapDrop", List.of("ALL")); // no Linux capabilities, even for root
        host.put("SecurityOpt", List.of("no-new-privileges")); // setuid binaries can't raise rights
        host.put("PidsLimit", spec.pids()); // processes and threads: stops fork bombs
        host.put("Memory", memory);
        host.put("MemorySwap", memory); // equal to Memory: no swap on top
        host.put("NanoCpus", Math.round(spec.cpus() * 1_000_000_000L));
        // No log file: the runner reads the output live (attach), so nothing the code prints is
        // written to the host's disk, however much it prints.
        host.put("LogConfig", Map.of("Type", "none"));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("Image", spec.image());
        body.put("Cmd", spec.command());
        body.put("User", USER); // not root
        body.put("WorkingDir", "/workspace");
        body.put("Labels", spec.labels());
        host.put(
                "Mounts",
                spec.mounts().stream()
                        .map(m -> Map.of(
                                "Type", "volume", "Source", m.volume(), "Target", m.target(), "ReadOnly", m.readOnly()))
                        .toList());
        body.put("NetworkDisabled", true);
        body.put("HostConfig", host);
        return body;
    }

    /**
     * Splits Docker's output stream into stdout and stderr, keeping the first {@code limitBytes}
     * of each. It reads to the end, dropping the rest as it arrives: the code is never blocked on
     * a full pipe, and a flood never sits in memory. Without a terminal, Docker sends frames: 8
     * header bytes (the stream, 1 stdout or 2 stderr; the payload size, big-endian, in the last
     * four), then the payload.
     */
    static Output demultiplex(InputStream body, int limitBytes) {
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        boolean truncated = false;
        var in = new DataInputStream(body);
        byte[] header = new byte[8];
        try {
            while (true) {
                try {
                    in.readFully(header);
                } catch (EOFException end) {
                    break;
                }
                int size = ((header[4] & 0xff) << 24)
                        | ((header[5] & 0xff) << 16)
                        | ((header[6] & 0xff) << 8)
                        | (header[7] & 0xff);
                ByteArrayOutputStream target = header[0] == 2 ? stderr : stdout;
                int kept = Math.min(size, limitBytes - target.size());
                target.write(in.readNBytes(kept));
                in.skipNBytes(size - kept); // past the limit: read through, never held in memory
                truncated |= size > kept;
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Output(text(stdout), text(stderr), truncated);
    }

    /** UTF-8; a character cut in half at the limit becomes U+FFFD. */
    private static String text(ByteArrayOutputStream bytes) {
        return bytes.toString(StandardCharsets.UTF_8);
    }

    private static String labelFilter(String label) {
        return URLEncoder.encode("{\"label\":[\"" + label + "\"]}", StandardCharsets.UTF_8);
    }

    private Response call(String method, String path, @Nullable Map<String, Object> body) {
        return body == null
                ? call(method, path, null, "")
                : call(method, path, JSON.writeValueAsBytes(body), "application/json");
    }

    private Response call(String method, String path, byte @Nullable [] body, String contentType) {
        Request.Builder request = Request.builder().method(method).path(API + path);
        if (body != null) {
            request.putHeader("Content-Type", contentType).bodyBytes(body);
        }
        try {
            return http.execute(request.build());
        } catch (RuntimeException e) {
            throw new SandboxException("Docker is not reachable: " + e.getMessage(), e);
        }
    }

    /** The response body as JSON when the status is one of {@code ok}; otherwise Docker's error. */
    private static JsonNode expect(Response response, String action, Integer... ok) {
        int status = response.getStatusCode();
        String text;
        try (InputStream in = response.getBody()) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SandboxException("Docker: could not " + action + ": " + e.getMessage(), e);
        }
        if (!Set.of(ok).contains(status)) {
            String message =
                    text.isBlank() ? "" : JSON.readTree(text).path("message").asString();
            throw new SandboxException("Docker: could not " + action + " (HTTP " + status + "): " + message);
        }
        return text.isBlank() ? JSON.missingNode() : JSON.readTree(text);
    }
}

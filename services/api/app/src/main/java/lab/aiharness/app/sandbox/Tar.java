package lab.aiharness.app.sandbox;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.SortedSet;
import java.util.TreeMap;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;

/**
 * Writes a tar archive (the POSIX "ustar" format), the format Docker's archive API takes. Small
 * on purpose: regular files and their folders, no links, no long names.
 *
 * <p>Deterministic: entries sorted, fixed time, owner root, read-only modes. The same files give
 * the same bytes, so a hash of the archive identifies its content.
 */
final class Tar {

    private static final int BLOCK = 512;

    private Tar() {}

    /**
     * An archive of {@code files}, path (relative, {@code /}-separated) to content. The folders
     * on each path are added as entries of their own. An empty {@code endMarker} file, if given,
     * is the last entry: tar is extracted in order, so once it exists every other file does.
     */
    static byte[] of(Map<String, byte[]> files, @Nullable String endMarker) {
        if (endMarker != null && (endMarker.contains("/") || files.containsKey(endMarker))) {
            throw new IllegalArgumentException("The end marker must be a new top-level file: " + endMarker);
        }
        var sorted = new TreeMap<>(files);
        SortedSet<String> folders = new TreeSet<>();
        for (String path : sorted.keySet()) {
            check(path);
            for (int slash = path.indexOf('/'); slash > 0; slash = path.indexOf('/', slash + 1)) {
                folders.add(path.substring(0, slash + 1));
            }
        }
        var out = new ByteArrayOutputStream();
        for (String folder : folders) {
            out.writeBytes(header(folder, 0, '5', 0755));
        }
        sorted.forEach((path, content) -> {
            out.writeBytes(header(path, content.length, '0', 0444));
            out.writeBytes(content);
            out.writeBytes(new byte[padding(content.length)]);
        });
        if (endMarker != null) {
            check(endMarker);
            out.writeBytes(header(endMarker, 0, '0', 0444));
        }
        out.writeBytes(new byte[2 * BLOCK]); // two empty blocks end the archive
        return out.toByteArray();
    }

    private static void check(String path) {
        if (path.isEmpty()
                || path.startsWith("/")
                || path.endsWith("/")
                || path.contains("//")
                || path.contains("\\")
                || ("/" + path + "/").contains("/../")
                || ("/" + path + "/").contains("/./")) {
            throw new IllegalArgumentException("Not a relative file path: " + path);
        }
        if (path.getBytes(StandardCharsets.UTF_8).length >= 100) {
            throw new IllegalArgumentException("Path longer than 99 bytes: " + path);
        }
    }

    private static byte[] header(String name, long size, char type, int mode) {
        byte[] header = new byte[BLOCK];
        put(header, 0, name.getBytes(StandardCharsets.UTF_8));
        put(header, 100, octal(mode, 8));
        put(header, 108, octal(0, 8)); // uid: root
        put(header, 116, octal(0, 8)); // gid: root
        put(header, 124, octal(size, 12));
        put(header, 136, octal(0, 12)); // modification time: 1970, so the bytes never change
        header[156] = (byte) type;
        put(header, 257, "ustar\0".getBytes(StandardCharsets.US_ASCII));
        put(header, 263, "00".getBytes(StandardCharsets.US_ASCII));
        // The checksum: the sum of every header byte, counting its own field as spaces.
        put(header, 148, "        ".getBytes(StandardCharsets.US_ASCII));
        long sum = 0;
        for (byte b : header) {
            sum += b & 0xff;
        }
        put(header, 148, (String.format("%06o", sum) + "\0 ").getBytes(StandardCharsets.US_ASCII));
        return header;
    }

    /** A number in octal, zero-padded, ending with a NUL byte, {@code width} bytes in all. */
    private static byte[] octal(long value, int width) {
        return (String.format("%0" + (width - 1) + "o", value) + "\0").getBytes(StandardCharsets.US_ASCII);
    }

    private static void put(byte[] header, int offset, byte[] value) {
        System.arraycopy(value, 0, header, offset, value.length);
    }

    private static int padding(int size) {
        return (BLOCK - size % BLOCK) % BLOCK;
    }
}

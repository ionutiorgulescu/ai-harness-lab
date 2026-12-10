package lab.aiharness.app.sandbox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The archives are checked with the system's own {@code tar}, not with our reading of the format. */
class TarTest {

    private static final Map<String, byte[]> FILES = Map.of(
            "README.md", bytes("# Data\n"),
            "prices/ACME.csv", bytes("date,close\n2023-01-03,100.5\n"),
            "prices/ZZZ.csv", bytes("x".repeat(1000)), // more than one 512-byte block
            "empty.csv", new byte[0]);

    @Test
    void tar_extracts_every_file_and_folder(@TempDir Path folder) throws Exception {
        Path archive = folder.resolve("data.tar");
        Files.write(archive, Tar.of(FILES, ".complete"));
        Path out = Files.createDirectory(folder.resolve("out"));

        Process tar = new ProcessBuilder("tar", "-xf", archive.toString(), "-C", out.toString())
                .redirectErrorStream(true)
                .start();
        String messages = new String(tar.getInputStream().readAllBytes(), StandardCharsets.UTF_8);

        assertThat(tar.waitFor()).as(messages).isZero();
        for (var file : FILES.entrySet()) {
            assertThat(out.resolve(file.getKey())).hasBinaryContent(file.getValue());
        }
        assertThat(out.resolve(".complete")).isEmptyFile();
    }

    @Test
    void the_end_marker_is_the_last_entry(@TempDir Path folder) throws Exception {
        Path archive = folder.resolve("data.tar");
        Files.write(archive, Tar.of(FILES, ".complete"));

        assertThat(list(archive))
                .containsExactly("prices/", "README.md", "empty.csv", "prices/ACME.csv", "prices/ZZZ.csv", ".complete");
    }

    @Test
    void the_same_files_give_the_same_bytes() {
        assertThat(Tar.of(Map.copyOf(FILES), null)).isEqualTo(Tar.of(FILES, null));
    }

    @Test
    void paths_that_could_escape_the_folder_are_refused() {
        for (String path : new String[] {"/etc/passwd", "../up.csv", "a/../../b", "a//b", "dir/", "a\\b"}) {
            assertThatThrownBy(() -> Tar.of(Map.of(path, new byte[0]), null))
                    .as(path)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> Tar.of(Map.of("x".repeat(100), new byte[0]), null))
                .hasMessageContaining("longer than 99 bytes");
    }

    private static java.util.List<String> list(Path archive) throws IOException, InterruptedException {
        Process tar = new ProcessBuilder("tar", "-tf", archive.toString()).start();
        String names = new String(tar.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(tar.waitFor()).isZero();
        return names.lines().toList();
    }

    private static byte[] bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}

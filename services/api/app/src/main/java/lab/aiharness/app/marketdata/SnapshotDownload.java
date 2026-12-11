package lab.aiharness.app.marketdata;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Downloads one ticker's snapshot file, by running the same script as {@code pnpm data:snapshot}
 * (one Yahoo client, already tested, that checks every response against the snapshot schema).
 * The command is fixed; the only value in it that came from a request is the symbol, checked
 * against {@link #SYMBOL} first, and passed as one argument, never through a shell.
 */
@Component
class SnapshotDownload {

    /** Letters, digits and . ^ = - : BRK-B, ^GSPC, EURUSD=X. As {@code GET /market/prices} accepts. */
    static final Pattern SYMBOL = Pattern.compile("[A-Z0-9.^=-]{1,15}");

    private static final Logger log = LoggerFactory.getLogger(SnapshotDownload.class);

    private final MarketDataProperties properties;

    SnapshotDownload(MarketDataProperties properties) {
        this.properties = properties;
    }

    /** Writes {@code <folder>/<symbol>.json}; false if Yahoo has no such ticker, or the download failed. */
    boolean fetch(String symbol, Path folder) {
        if (!SYMBOL.matcher(symbol).matches()) {
            throw new IllegalArgumentException("Not a ticker symbol: " + symbol);
        }
        Path output = folder.resolve("download.log"); // the importer reads only *.json
        List<String> command = List.of(
                properties.node(),
                properties.script(),
                "--symbols",
                symbol,
                "--allow-new",
                "--force",
                "--throttle-ms",
                "0",
                "--universe",
                properties.universe().toString(),
                "--out",
                folder.toString());
        try {
            Process process = new ProcessBuilder(command)
                    .redirectErrorStream(true)
                    .redirectOutput(output.toFile())
                    .start();
            if (!process.waitFor(properties.fetchTimeout().toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                log.warn("Download of {} took longer than {}; stopped", symbol, properties.fetchTimeout());
                return false;
            }
            boolean written = process.exitValue() == 0 && Files.exists(folder.resolve(symbol + ".json"));
            if (!written) {
                log.warn("Download of {} failed (exit {}): {}", symbol, process.exitValue(), problems(output));
            }
            return written;
        } catch (IOException e) {
            log.warn("Download of {} couldn't start: {}", symbol, e.getMessage());
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** The script's warnings and errors (why it failed, not just that it did), at most 1000 characters. */
    private static String problems(Path file) {
        try {
            String lines = String.join(
                    " | ",
                    Files.readAllLines(file).stream()
                            .filter(line -> line.startsWith("warn") || line.startsWith("error"))
                            .toList());
            return lines.isEmpty() ? "(no output)" : lines.substring(0, Math.min(lines.length(), 1000));
        } catch (IOException e) {
            return "(no output)";
        }
    }
}

package lab.aiharness.app.marketdata;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.InstantSource;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Market data as a read-through cache (ADR 0020): the tools read Postgres, and a ticker that is
 * missing, or whose data is older than {@code maxAge}, is fetched from Yahoo Finance first. Like
 * a cache-aside service in NestJS, with Postgres as the cache: the data needs SQL, so no Redis.
 *
 * <p>One download per ticker at a time: a second call for the same ticker waits, then finds it
 * fresh. A failed refresh keeps the old data and says how old it is. The policy's caps keep a
 * run (or a planted headline) from filling the data with tickers.
 */
@Service
public class LiveMarketData {

    /**
     * The ticker can be answered from the data.
     *
     * @param dataAsOf the last trading day the data has, null if it has no prices
     * @param warning for the model when a refresh failed and older data is used
     */
    public record Checked(
            String symbol,
            @Nullable LocalDate dataAsOf,
            @Nullable String warning) {}

    /** No data for the ticker, and none could be fetched: the message is for the model. */
    public static final class UnavailableException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final String answer;

        UnavailableException(String answer) {
            super(answer);
            this.answer = answer;
        }

        /** Why, for the model. */
        public String answer() {
            return answer;
        }
    }

    private final JdbcClient jdbc;
    private final MarketDataImporter importer;
    private final SnapshotDownload download;
    private final MarketDataProperties properties;
    private final InstantSource clock;
    private final ConcurrentHashMap<String, ReentrantLock> locks = new ConcurrentHashMap<>();

    LiveMarketData(
            JdbcClient jdbc,
            MarketDataImporter importer,
            SnapshotDownload download,
            MarketDataProperties properties,
            InstantSource clock) {
        this.jdbc = jdbc;
        this.importer = importer;
        this.download = download;
        this.properties = properties;
        this.clock = clock;
    }

    public boolean live() {
        return properties.live();
    }

    /**
     * Makes sure the data can answer for {@code symbol}, fetching it if it is missing or stale.
     *
     * @param runId the run asking, for the cap on new tickers; null outside a run
     * @throws UnavailableException if there is no data and none could be fetched
     */
    public Checked check(String symbol, @Nullable String runId) {
        Optional<Instant> fetched = fetchedAt(symbol);
        if (!properties.live() || fetched.filter(this::fresh).isPresent()) {
            return stored(symbol, fetched, null);
        }
        if (fetched.isEmpty()) {
            admit(symbol, runId);
        }
        ReentrantLock lock = locks.computeIfAbsent(symbol, s -> new ReentrantLock());
        lock.lock();
        try {
            Optional<Instant> now = fetchedAt(symbol); // another call may have fetched it meanwhile
            if (now.filter(this::fresh).isPresent()) {
                return stored(symbol, now, null);
            }
            if (!fetchAndImport(symbol)) {
                return stored(
                        symbol,
                        now,
                        now.map(at -> "Couldn't refresh " + symbol
                                        + " from Yahoo Finance just now; this data was fetched on "
                                        + at.toString().substring(0, 10) + ".")
                                .orElse(null));
            }
            if (now.isEmpty() && runId != null) {
                jdbc.sql("update securities set added_by_run = cast(:run as uuid) where symbol = :symbol")
                        .param("run", runId)
                        .param("symbol", symbol)
                        .update();
            }
            return stored(symbol, fetchedAt(symbol), null);
        } finally {
            lock.unlock();
        }
    }

    /** Fetches the ticker again now, whatever its age: one step of a refresh. False if it failed. */
    boolean refresh(String symbol) {
        ReentrantLock lock = locks.computeIfAbsent(symbol, s -> new ReentrantLock());
        lock.lock();
        try {
            return fetchAndImport(symbol);
        } finally {
            lock.unlock();
        }
    }

    private boolean fresh(Instant fetchedAt) {
        return fetchedAt.plus(properties.maxAge()).isAfter(clock.instant());
    }

    /** A new ticker: refused, with the reason for the model, if it would break a cap. */
    private void admit(String symbol, @Nullable String runId) {
        if (!SnapshotDownload.SYMBOL.matcher(symbol).matches()) {
            throw new UnavailableException("'" + symbol + "' is not a ticker symbol, e.g. KO or BRK-B.");
        }
        int all =
                jdbc.sql("select count(*) from securities").query(Integer.class).single();
        if (all >= properties.maxTickers()) {
            throw new UnavailableException("The data holds the most tickers allowed (" + properties.maxTickers()
                    + "), so " + symbol + " can't be added. Answer with the tickers you have.");
        }
        if (runId != null) {
            int added = jdbc.sql("select count(*) from securities where added_by_run = cast(:run as uuid)")
                    .param("run", runId)
                    .query(Integer.class)
                    .single();
            if (added >= properties.maxNewTickersPerRun()) {
                throw new UnavailableException("This run has already added " + added
                        + " new tickers, the most one run may add, so " + symbol
                        + " can't be added. Answer with the tickers you have.");
            }
        }
    }

    private Checked stored(String symbol, Optional<Instant> fetched, @Nullable String warning) {
        if (fetched.isEmpty()) {
            throw new UnavailableException(
                    properties.live()
                            ? "No data for '" + symbol + "': Yahoo Finance has no such ticker, or couldn't be"
                                    + " reached. Check the symbol (a class of shares is written BRK-B)."
                            : "Unknown ticker '" + symbol + "'. Call list_tickers for the symbols available.");
        }
        LocalDate asOf = jdbc.sql("select max(date) from daily_prices where symbol = :symbol having count(*) > 0")
                .param("symbol", symbol)
                .query(LocalDate.class)
                .optional()
                .orElse(null);
        return new Checked(symbol, asOf, warning);
    }

    private Optional<Instant> fetchedAt(String symbol) {
        return jdbc.sql("select fetched_at from securities where symbol = :symbol")
                .param("symbol", symbol)
                .query(OffsetDateTime.class)
                .optional()
                .map(OffsetDateTime::toInstant);
    }

    /** Downloads into a folder of its own, imports it, and removes the folder. */
    private boolean fetchAndImport(String symbol) {
        Path folder = null;
        try {
            folder = Files.createTempDirectory("market-data-");
            return download.fetch(symbol, folder)
                    && importer.importFolder(folder).imported().contains(symbol + ".json");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            if (folder != null) {
                delete(folder);
            }
        }
    }

    /** Best effort: a temp folder left behind is harmless. */
    private static void delete(Path folder) {
        try (Stream<Path> files = Files.walk(folder)) {
            for (Path path : files.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            // left for the OS to clean up
        }
    }
}

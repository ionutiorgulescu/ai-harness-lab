package lab.aiharness.app.marketdata;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Fetches every ticker in the data again, in the background: the console's "Refresh all". One
 * ticker at a time, with a pause between them so Yahoo doesn't rate-limit; a ticker that fails
 * keeps its data. Only one refresh runs at once. Its progress is kept in memory: a restart forgets
 * it, and the data it already fetched stays.
 */
@Service
class MarketRefresh {

    /** How a refresh is going, or how the last one went. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Status(
            boolean running,
            int done,
            int total,
            List<String> failed,
            Instant startedAt,
            @Nullable Instant finishedAt) {

        Status {
            failed = List.copyOf(failed);
        }
    }

    /** A refresh can't start now: the message says why. */
    static final class RefusedException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        RefusedException(String message) {
            super(message);
        }
    }

    private static final Logger log = LoggerFactory.getLogger(MarketRefresh.class);

    private final LiveMarketData live;
    private final MarketQueries queries;
    private final MarketDataProperties properties;
    private @Nullable Status status;

    MarketRefresh(LiveMarketData live, MarketQueries queries, MarketDataProperties properties) {
        this.live = live;
        this.queries = queries;
        this.properties = properties;
    }

    synchronized @Nullable Status status() {
        return status;
    }

    /** Starts a refresh of every ticker, and returns its first status. */
    synchronized Status start() {
        if (!properties.live()) {
            throw new RefusedException(
                    "Market data is offline (harness.market-data.live is false): nothing is fetched.");
        }
        if (status != null && status.running()) {
            throw new RefusedException(
                    "A refresh is already running: " + status.done() + " of " + status.total() + " tickers done.");
        }
        List<String> symbols =
                queries.tickers().stream().map(MarketQueries.Ticker::symbol).toList();
        status = new Status(true, 0, symbols.size(), List.of(), Instant.now(), null);
        Thread.ofVirtual().name("market-refresh").start(() -> refresh(symbols));
        return status;
    }

    private void refresh(List<String> symbols) {
        List<String> failed = new ArrayList<>();
        try {
            for (int i = 0; i < symbols.size(); i++) {
                if (i > 0) {
                    Thread.sleep(properties.refreshPause());
                }
                String symbol = symbols.get(i);
                if (!live.refresh(symbol)) {
                    failed.add(symbol);
                }
                progress(i + 1, failed, false);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException e) {
            log.warn("Refresh stopped: {}", e.toString());
        } finally {
            progress(-1, failed, true);
            log.info("Refresh of {} tickers finished; {} failed {}", symbols.size(), failed.size(), failed);
        }
    }

    private synchronized void progress(int done, List<String> failed, boolean finished) {
        Status current = java.util.Objects.requireNonNull(status);
        status = new Status(
                !finished,
                done < 0 ? current.done() : done,
                current.total(),
                failed,
                current.startedAt(),
                finished ? Instant.now() : null);
    }
}

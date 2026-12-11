package lab.aiharness.app.marketdata;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * Where market data comes from: {@code harness.market-data.*} in application.yaml (ADR 0020).
 * Live, a ticker is fetched from Yahoo Finance the first time it is asked about, and again once
 * its data is older than {@code maxAge}; offline, only what is already stored is used, so tests
 * and evals see the same data every time.
 *
 * @param live fetch missing and stale tickers; false: the stored data only
 * @param node the Node.js executable that runs the download script
 * @param script the download script ({@code packages/market-data}, built by {@code pnpm data:build})
 * @param universe the starter ticker list the script reads
 * @param maxAge how old a ticker's data may be before it is fetched again
 * @param fetchTimeout the longest one ticker's download may take
 * @param maxNewTickersPerRun how many tickers one run may add
 * @param maxTickers how many tickers the data may hold in all
 * @param refreshPause the wait between tickers when refreshing them all, so Yahoo doesn't rate-limit
 */
@ConfigurationProperties("harness.market-data")
@Validated
record MarketDataProperties(
        boolean live,
        @NotBlank String node,
        @NotBlank String script,
        @NotBlank String universe,
        @NotNull Duration maxAge,
        @NotNull Duration fetchTimeout,
        @Min(0) @Max(20) int maxNewTickersPerRun,
        @Min(1) @Max(5000) int maxTickers,
        @NotNull Duration refreshPause) {}

package lab.aiharness.app.marketdata;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import lab.aiharness.app.sandbox.SandboxFiles;
import org.springframework.jdbc.core.ResultSetExtractor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The market data as CSV files for the sandbox's {@code /data}: one price file per ticker, one
 * file each for securities, dividends, splits and financials, and a README describing them.
 *
 * <p>News is left out on purpose: headlines are untrusted third-party text, and code has no use
 * for them. The model reads news only through {@code get_news}, labelled as untrusted.
 */
@Component
public class MarketDataFiles implements SandboxFiles {

    private final JdbcClient jdbc;

    MarketDataFiles(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Snapshot time and row counts: every import that changes the data changes this. */
    @Override
    public Optional<String> fingerprint() {
        return jdbc.sql("""
                        select concat_ws('|', max(fetched_at)::text, count(*),
                            (select count(*) from daily_prices), (select count(*) from dividends),
                            (select count(*) from splits), (select count(*) from financial_statements))
                        from securities having count(*) > 0
                        """).query(String.class).optional();
    }

    @Override
    public Map<String, byte[]> files() {
        Map<String, byte[]> files = new LinkedHashMap<>();
        files.put("README.md", readme());
        files.put("securities.csv", csv("""
                select symbol, name, quote_type, exchange, currency, sector, industry, country, employees,
                       price, previous_close,
                       to_char(market_time at time zone 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"') as market_time
                from securities order by symbol
                """));
        List<String> symbols = jdbc.sql("select distinct symbol from daily_prices order by symbol")
                .query(String.class)
                .list();
        for (String symbol : symbols) {
            files.put("prices/" + symbol + ".csv", csv("""
                    select date, open, high, low, close, adj_close, volume
                    from daily_prices where symbol = ? order by date
                    """, symbol));
        }
        files.put("dividends.csv", csv("select symbol, date, amount from dividends order by symbol, date"));
        files.put("splits.csv", csv("select symbol, date, numerator, denominator from splits order by symbol, date"));
        files.put("financials.csv", csv("select * from financial_statements order by symbol, period_type, period_end"));
        return files;
    }

    /**
     * A query's result as CSV (RFC 4180): a header row, then one line per row. Values are
     * Postgres's own text, so decimals stay exact; null is an empty field.
     */
    private byte[] csv(String sql, Object... parameters) {
        ResultSetExtractor<String> toCsv = MarketDataFiles::csv;
        String text = jdbc.sql(sql).params(parameters).query(toCsv);
        return text == null ? new byte[0] : text.getBytes(StandardCharsets.UTF_8);
    }

    private static String csv(ResultSet rows) throws SQLException {
        ResultSetMetaData meta = rows.getMetaData();
        var out = new StringBuilder();
        for (int column = 1; column <= meta.getColumnCount(); column++) {
            out.append(column > 1 ? "," : "").append(field(meta.getColumnLabel(column)));
        }
        out.append('\n');
        while (rows.next()) {
            for (int column = 1; column <= meta.getColumnCount(); column++) {
                String value = rows.getString(column);
                out.append(column > 1 ? "," : "").append(value == null ? "" : field(value));
            }
            out.append('\n');
        }
        return out.toString();
    }

    /** Quoted when it holds a comma, a quote or a line break; quotes inside are doubled. */
    private static String field(String value) {
        boolean quote = value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0;
        return quote ? '"' + value.replace("\"", "\"\"") + '"' : value;
    }

    private static byte[] readme() {
        try (InputStream in = MarketDataFiles.class.getResourceAsStream("/sandbox/data-README.md")) {
            if (in == null) {
                throw new IllegalStateException("sandbox/data-README.md is missing from the classpath");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

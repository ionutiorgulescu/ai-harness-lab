package lab.aiharness.app.tools;

import java.time.LocalDate;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * The period a price tool measures: a named one ({@code ytd}, {@code 1y}, {@code 2022}...), worked
 * out here from today's date, or two dates. A small model is unreliable at date arithmetic, and
 * worse when "now" is later than its training ("this year" came back as its training year), so
 * the common periods are not left to it.
 *
 * @param name the named period the call gave, null for two dates
 */
record Period(LocalDate from, LocalDate to, @Nullable String name) {

    /** The tools' JSON Schema for the three ways to give a period. */
    static final String PROPERTIES = """
            "period": {"type": "string", "pattern": "^(ytd|1m|3m|6m|1y|3y|5y|10y|[0-9]{4})$",
              "description": "Instead of from and to, a period worked out from today's date: ytd (this year so far: use it for \\"this year\\"), 1m, 3m, 6m (the last months), 1y, 3y, 5y, 10y (the last 12 months, 3 years...), or a calendar year like 2022. Use it for any of these."},
            "from": {"type": "string", "format": "date", "description": "Start date, YYYY-MM-DD (with to, instead of period)"},
            "to": {"type": "string", "format": "date", "description": "End date, YYYY-MM-DD (with from, instead of period)"}""";

    private static final Pattern YEAR = Pattern.compile("[0-9]{4}");

    /** The call's period: {@code period}, or {@code from} and {@code to}; never both. */
    static Period of(Arguments arguments, LocalDate today) {
        boolean named = arguments.has("period");
        boolean dated = arguments.has("from") || arguments.has("to");
        if (named && dated) {
            throw new ToolProblem("Give either 'period' or 'from' and 'to', not both.");
        }
        if (!named && !dated) {
            throw new ToolProblem(
                    "Give a 'period' (ytd, 1m, 3m, 6m, 1y, 3y, 5y, 10y or a year like 2022), or 'from' and 'to'.");
        }
        Period period = named
                ? named(arguments.string("period").toLowerCase(Locale.ROOT), today)
                : new Period(arguments.date("from"), arguments.date("to"), null);
        if (period.from().isAfter(period.to())) {
            throw new ToolProblem("'from' (" + period.from() + ") is after 'to' (" + period.to() + ").");
        }
        return period;
    }

    private static Period named(String name, LocalDate today) {
        return switch (name) {
            case "ytd" -> new Period(today.withDayOfYear(1), today, name);
            case "1m" -> new Period(today.minusMonths(1), today, name);
            case "3m" -> new Period(today.minusMonths(3), today, name);
            case "6m" -> new Period(today.minusMonths(6), today, name);
            case "1y" -> new Period(today.minusYears(1), today, name);
            case "3y" -> new Period(today.minusYears(3), today, name);
            case "5y" -> new Period(today.minusYears(5), today, name);
            case "10y" -> new Period(today.minusYears(10), today, name);
            default -> year(name, today);
        };
    }

    /** A calendar year: the whole of it, or up to today if it is this year. */
    private static Period year(String name, LocalDate today) {
        if (!YEAR.matcher(name).matches()) {
            throw new ToolProblem(
                    "'period' must be ytd, 1m, 3m, 6m, 1y, 3y, 5y, 10y or a year like 2022, not '" + name + "'.");
        }
        int year = Integer.parseInt(name);
        if (year > today.getYear()) {
            throw new ToolProblem("The year " + year + " hasn't started: today is " + today + ".");
        }
        LocalDate end = LocalDate.of(year, 12, 31);
        return new Period(LocalDate.of(year, 1, 1), end.isAfter(today) ? today : end, name);
    }
}

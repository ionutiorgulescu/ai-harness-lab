package lab.aiharness.app.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Named periods are worked out from today's date, here 2026-12-11, never by the model. */
class PeriodTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 11);

    @ParameterizedTest(name = "{0} is {1} to {2}")
    @CsvSource({
        "ytd, 2026-01-01, 2026-12-11", // "this year": the model had sent 2025-01-01
        "1m, 2026-11-11, 2026-12-11", // "last month": it had sent two months
        "3m, 2026-09-11, 2026-12-11",
        "6m, 2026-06-11, 2026-12-11",
        "1y, 2025-12-11, 2026-12-11",
        "3y, 2023-12-11, 2026-12-11",
        "5y, 2021-12-11, 2026-12-11",
        "10y, 2016-12-11, 2026-12-11",
        "2022, 2022-01-01, 2022-12-31",
        "2026, 2026-01-01, 2026-12-11", // this year: up to today
        "YTD, 2026-01-01, 2026-12-11" // as the model may write it
    })
    void a_named_period_is_worked_out_from_today(String name, LocalDate from, LocalDate to) {
        Period period = Period.of(arguments("{\"period\": \"" + name + "\"}"), TODAY);

        assertThat(period.from()).isEqualTo(from);
        assertThat(period.to()).isEqualTo(to);
        assertThat(period.name()).isEqualTo(name.toLowerCase(java.util.Locale.ROOT));
    }

    @Test
    void two_dates_are_taken_as_given() {
        Period period = Period.of(arguments("{\"from\": \"2023-01-01\", \"to\": \"2023-06-30\"}"), TODAY);

        assertThat(period).isEqualTo(new Period(LocalDate.of(2023, 1, 1), LocalDate.of(2023, 6, 30), null));
    }

    @Test
    void mistakes_come_back_as_problems_the_model_can_fix() {
        assertThatThrownBy(() -> Period.of(arguments("{\"period\": \"ytd\", \"from\": \"2026-01-01\"}"), TODAY))
                .hasMessage("Give either 'period' or 'from' and 'to', not both.");
        assertThatThrownBy(() -> Period.of(arguments("{}"), TODAY)).hasMessageStartingWith("Give a 'period'");
        assertThatThrownBy(() -> Period.of(arguments("{\"period\": \"last month\"}"), TODAY))
                .hasMessageContaining("not 'last month'");
        assertThatThrownBy(() -> Period.of(arguments("{\"period\": \"2027\"}"), TODAY))
                .hasMessage("The year 2027 hasn't started: today is 2026-12-11.");
    }

    private static Arguments arguments(String json) {
        return new Arguments(ToolJson.object(json));
    }
}

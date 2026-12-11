package lab.aiharness.app.paper;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** An order or a watchlist change knows its run from its call's idempotency key alone. */
class RunOfKeyTest {

    @Test
    void the_run_is_the_uuid_in_front_of_the_call_id() {
        assertThat(PaperAccount.runOf("6b20e20e-5921-4180-8ebe-4601c5a5d46c:call_1"))
                .isEqualTo("6b20e20e-5921-4180-8ebe-4601c5a5d46c");
    }

    @Test
    void a_key_made_outside_a_run_has_none() {
        assertThat(PaperAccount.runOf("call_1")).isNull();
        assertThat(PaperAccount.runOf("not-a-uuid:call_1")).isNull();
        assertThat(PaperAccount.runOf(":call_1")).isNull();
        assertThat(PaperAccount.runOf(null)).isNull();
    }
}

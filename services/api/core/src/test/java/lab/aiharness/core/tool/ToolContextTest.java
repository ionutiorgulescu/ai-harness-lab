package lab.aiharness.core.tool;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** A call knows its run from its idempotency key alone. */
class ToolContextTest {

    @Test
    void the_run_is_the_uuid_in_front_of_the_call_id() {
        assertThat(new ToolContext("6b20e20e-5921-4180-8ebe-4601c5a5d46c:call_1").runId())
                .contains("6b20e20e-5921-4180-8ebe-4601c5a5d46c");
    }

    @Test
    void a_key_made_outside_a_run_has_none() {
        assertThat(new ToolContext("call_1").runId()).isEmpty();
        assertThat(new ToolContext("not-a-uuid:call_1").runId()).isEmpty();
        assertThat(new ToolContext(":call_1").runId()).isEmpty();
    }
}

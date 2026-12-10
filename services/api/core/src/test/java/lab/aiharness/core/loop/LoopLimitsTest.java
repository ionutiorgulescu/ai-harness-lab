package lab.aiharness.core.loop;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;

class LoopLimitsTest {

    @Test
    void every_limit_must_allow_something() {
        Duration minute = Duration.ofMinutes(1);
        assertThatThrownBy(() -> new LoopLimits(0, 1, minute, 1)).hasMessageContaining("maxSteps");
        assertThatThrownBy(() -> new LoopLimits(1, 0, minute, 1)).hasMessageContaining("tokenBudget");
        assertThatThrownBy(() -> new LoopLimits(1, 1, Duration.ZERO, 1)).hasMessageContaining("timeout");
        assertThatThrownBy(() -> new LoopLimits(1, 1, minute, 0)).hasMessageContaining("maxIdenticalCalls");
    }
}

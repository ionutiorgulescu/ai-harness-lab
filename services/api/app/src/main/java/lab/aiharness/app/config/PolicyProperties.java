package lab.aiharness.app.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import lab.aiharness.core.policy.MoneyNeedsApproval;
import lab.aiharness.core.policy.Policy;
import lab.aiharness.core.policy.WriteBudget;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The guardrails on tool calls: {@code harness.policy.*} in application.yaml, turned into core's
 * {@link Policy}. Checked before every call the model asks for; reads are always allowed, calls
 * that move money (paper money) wait for a person.
 *
 * @param maxWritesPerRun calls with side effects one run may make
 */
@ConfigurationProperties("harness.policy")
@Validated
public record PolicyProperties(@Min(0) @Max(50) int maxWritesPerRun) {

    public Policy policy() {
        return new Policy(List.of(new WriteBudget(maxWritesPerRun), new MoneyNeedsApproval()));
    }
}

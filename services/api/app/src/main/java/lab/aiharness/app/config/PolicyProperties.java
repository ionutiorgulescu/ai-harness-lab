package lab.aiharness.app.config;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import lab.aiharness.app.tools.PlacePaperOrderTool;
import lab.aiharness.core.json.JsonNumber;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.policy.ArgumentRule;
import lab.aiharness.core.policy.MoneyNeedsApproval;
import lab.aiharness.core.policy.Policy;
import lab.aiharness.core.policy.UntrustedInput;
import lab.aiharness.core.policy.WriteBudget;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The guardrails on tool calls: {@code harness.policy.*} in application.yaml, turned into core's
 * {@link Policy}. Checked before every call the model asks for; reads are always allowed, calls
 * that move money (paper money) wait for a person, and so does every change once the run has read
 * untrusted text (news). A refusal wins: an order over the size limit is refused before anyone
 * is asked.
 *
 * @param maxWritesPerRun calls with side effects one run may make
 * @param maxSharesPerOrder the most shares one paper order may buy or sell
 */
@ConfigurationProperties("harness.policy")
@Validated
public record PolicyProperties(
        @Min(0) @Max(50) int maxWritesPerRun,
        @Min(1) @Max(1_000_000) int maxSharesPerOrder) {

    public static final String ORDER_SIZE = "order-size";

    public Policy policy() {
        return new Policy(List.of(
                new WriteBudget(maxWritesPerRun),
                new ArgumentRule(ORDER_SIZE, PlacePaperOrderTool.NAME, this::orderTooBig),
                new UntrustedInput(), // before money: its reason is the one a person should read
                new MoneyNeedsApproval()));
    }

    private Optional<String> orderTooBig(JsonObject arguments) {
        return arguments
                .get("quantity")
                .filter(JsonNumber.class::isInstance)
                .map(quantity -> ((JsonNumber) quantity).value())
                .filter(quantity -> quantity.compareTo(BigDecimal.valueOf(maxSharesPerOrder)) > 0)
                .map(quantity -> "An order may be at most " + maxSharesPerOrder + " shares; this one is "
                        + quantity.toPlainString() + ".");
    }
}

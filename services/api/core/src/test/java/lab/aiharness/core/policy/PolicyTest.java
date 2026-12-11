package lab.aiharness.core.policy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import lab.aiharness.core.json.JsonObject;
import lab.aiharness.core.policy.ProposedCall.EarlierCall;
import lab.aiharness.core.tool.SideEffect;
import org.junit.jupiter.api.Test;

class PolicyTest {

    private static final JsonObject NO_ARGUMENTS = JsonObject.builder().build();

    private static final Rule REFUSE_ALL = call -> Optional.of(new Decision.Deny("refuse-all", "never"));

    private static ProposedCall call(SideEffect effect, EarlierCall... earlier) {
        return new ProposedCall("record_trade", NO_ARGUMENTS, effect, List.of(earlier));
    }

    private static EarlierCall wrote(boolean ran) {
        return new EarlierCall("record_trade", SideEffect.MONEY, ran);
    }

    @Test
    void a_call_that_changes_nothing_is_always_allowed() {
        Policy policy = new Policy(List.of(REFUSE_ALL));

        assertThat(policy.decide(call(SideEffect.NONE))).isEqualTo(Decision.ALLOW);
        assertThat(policy.decide(call(SideEffect.WRITE))).isInstanceOf(Decision.Deny.class);
    }

    @Test
    void the_first_rule_that_refuses_wins() {
        Rule second = c -> Optional.of(new Decision.Deny("second", "also no"));
        Rule fine = c -> Optional.empty();

        Decision decision = new Policy(List.of(fine, REFUSE_ALL, second)).decide(call(SideEffect.MONEY));

        assertThat(decision).isEqualTo(new Decision.Deny("refuse-all", "never"));
        assertThat(new Policy(List.of(fine)).decide(call(SideEffect.MONEY))).isEqualTo(Decision.ALLOW);
    }

    @Test
    void the_write_budget_counts_changes_that_ran() {
        WriteBudget budget = new WriteBudget(2);
        EarlierCall read = new EarlierCall("get_quote", SideEffect.NONE, true);

        assertThat(budget.check(call(SideEffect.MONEY, wrote(true), read, wrote(false))))
                .isEmpty(); // one change ran: a read and a refused call don't count
        assertThat(budget.check(call(SideEffect.MONEY, wrote(true), wrote(true))))
                .contains(new Decision.Deny(
                        "write-budget", "This run has already made 2 changes, the most one run may make"));
        assertThat(new WriteBudget(0).check(call(SideEffect.WRITE))).isPresent();
        assertThatThrownBy(() -> new WriteBudget(-1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void an_argument_rule_checks_only_its_own_tool() {
        ArgumentRule rule = new ArgumentRule("no-orders", "place_order", arguments -> Optional.of("no orders today"));

        assertThat(rule.check(call(SideEffect.MONEY))).isEmpty(); // record_trade, not place_order
        assertThat(rule.check(new ProposedCall("place_order", NO_ARGUMENTS, SideEffect.MONEY, Collections.emptyList())))
                .contains(new Decision.Deny("no-orders", "no orders today"));
    }

    @Test
    void a_money_call_waits_for_a_person_unless_one_approved_it() {
        Policy policy = new Policy(List.of(new MoneyNeedsApproval()));

        assertThat(policy.decide(call(SideEffect.MONEY)))
                .isEqualTo(new Decision.NeedsApproval(
                        "money-needs-approval", "It moves money (paper money): a person decides"));
        assertThat(policy.decide(new ProposedCall("record_trade", NO_ARGUMENTS, SideEffect.MONEY, List.of(), true)))
                .isEqualTo(Decision.ALLOW);
        assertThat(policy.decide(call(SideEffect.WRITE))).isEqualTo(Decision.ALLOW);
    }

    @Test
    void a_refusal_wins_over_approval_whatever_the_order_and_even_once_approved() {
        Policy policy = new Policy(List.of(new MoneyNeedsApproval(), new WriteBudget(1)));
        EarlierCall[] oneChangeMade = {wrote(true)};

        assertThat(policy.decide(call(SideEffect.MONEY, oneChangeMade))).isInstanceOf(Decision.Deny.class);
        assertThat(policy.decide(
                        new ProposedCall("record_trade", NO_ARGUMENTS, SideEffect.MONEY, List.of(oneChangeMade), true)))
                .isInstanceOf(Decision.Deny.class);
    }

    @Test
    void after_untrusted_text_every_change_waits_for_a_person() {
        Policy policy = new Policy(List.of(new UntrustedInput(), new MoneyNeedsApproval()));
        EarlierCall news = new EarlierCall("get_news", SideEffect.NONE, true, true);
        EarlierCall quote = new EarlierCall("get_quote", SideEffect.NONE, true, false);
        EarlierCall refusedNews = new EarlierCall("get_news", SideEffect.NONE, false, true);

        assertThat(policy.decide(call(SideEffect.WRITE, quote))).isEqualTo(Decision.ALLOW); // our own data
        assertThat(policy.decide(call(SideEffect.WRITE, refusedNews))).isEqualTo(Decision.ALLOW); // never read
        assertThat(policy.decide(call(SideEffect.WRITE, news, quote)))
                .isEqualTo(new Decision.NeedsApproval(
                        "untrusted-input",
                        "This run read untrusted text (get_news) before this call: a person decides"));
        // Money waits anyway; the untrusted text is the reason shown, as it comes first.
        assertThat(policy.decide(call(SideEffect.MONEY, news)))
                .isInstanceOfSatisfying(
                        Decision.NeedsApproval.class,
                        ask -> assertThat(ask.rule()).isEqualTo("untrusted-input"));
        assertThat(policy.decide(new ProposedCall("save_note", NO_ARGUMENTS, SideEffect.WRITE, List.of(news), true)))
                .isEqualTo(Decision.ALLOW); // a person approved it
        assertThat(policy.decide(call(SideEffect.NONE, news))).isEqualTo(Decision.ALLOW); // reading on is fine
    }
}

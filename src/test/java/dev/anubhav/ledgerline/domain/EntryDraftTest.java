package dev.anubhav.ledgerline.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class EntryDraftTest {
    private final UUID cash = UUID.randomUUID();
    private final UUID revenue = UUID.randomUUID();
    private final UUID usdCash = UUID.randomUUID();
    private final LocalDate today = LocalDate.of(2026, 12, 6);

    private PostingLine line(UUID account, Side side, String amount, String ccy) {
        return new PostingLine(account, side, Money.of(amount, ccy));
    }

    @Test
    void acceptsABalancedMultiLegEntry() {
        var entry = new EntryDraft(
                "sale",
                today,
                List.of(
                        line(cash, Side.DEBIT, "118.00", "INR"),
                        line(revenue, Side.CREDIT, "100.00", "INR"),
                        line(revenue, Side.CREDIT, "18.00", "INR")));
        assertThat(entry.lines()).hasSize(3);
    }

    @Test
    void rejectsAnUnbalancedEntry() {
        assertThatThrownBy(() -> new EntryDraft(
                        "bad",
                        today,
                        List.of(line(cash, Side.DEBIT, "100.00", "INR"), line(revenue, Side.CREDIT, "99.99", "INR"))))
                .isInstanceOf(UnbalancedEntryException.class)
                .hasMessageContaining("0.01 INR");
    }

    @Test
    void balancesEachCurrencySeparately() {
        // 100 INR debit against 100 USD credit sums to zero numerically but is not balanced.
        assertThatThrownBy(() -> new EntryDraft(
                        "fx",
                        today,
                        List.of(line(cash, Side.DEBIT, "100", "INR"), line(usdCash, Side.CREDIT, "100", "USD"))))
                .isInstanceOf(UnbalancedEntryException.class);
    }

    @Test
    void needsAtLeastTwoLegsAndPositiveAmounts() {
        assertThatThrownBy(() -> new EntryDraft("one", today, List.of(line(cash, Side.DEBIT, "1", "INR"))))
                .isInstanceOf(UnbalancedEntryException.class);
        assertThatThrownBy(() -> line(cash, Side.DEBIT, "0", "INR")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> line(cash, Side.DEBIT, "-5", "INR")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aReversalSwapsEverySideAndStillBalances() {
        var original = List.of(line(cash, Side.DEBIT, "50.00", "INR"), line(revenue, Side.CREDIT, "50.00", "INR"));
        var reversal = EntryDraft.reversalOf("undo", today, original);
        assertThat(reversal.lines()).extracting(PostingLine::side).containsExactly(Side.CREDIT, Side.DEBIT);
        long net = original.stream().mapToLong(PostingLine::signedMinor).sum()
                + reversal.lines().stream().mapToLong(PostingLine::signedMinor).sum();
        assertThat(net).isZero();
    }

    @Test
    void naturalBalanceFollowsTheNormalSide() {
        assertThat(AccountType.ASSET.naturalBalance(500)).isEqualTo(500);
        assertThat(AccountType.LIABILITY.naturalBalance(-500)).isEqualTo(500);
        assertThat(AccountType.REVENUE.normalSide()).isEqualTo(Side.CREDIT);
    }
}

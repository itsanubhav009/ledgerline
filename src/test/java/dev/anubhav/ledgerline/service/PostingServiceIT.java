package dev.anubhav.ledgerline.service;

import static dev.anubhav.ledgerline.Fixtures.TODAY;
import static dev.anubhav.ledgerline.Fixtures.account;
import static dev.anubhav.ledgerline.Fixtures.transfer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.anubhav.ledgerline.IntegrationTest;
import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.domain.EntryDraft;
import dev.anubhav.ledgerline.domain.LedgerException;
import dev.anubhav.ledgerline.domain.Money;
import dev.anubhav.ledgerline.domain.PostingLine;
import dev.anubhav.ledgerline.domain.PostingResult;
import dev.anubhav.ledgerline.domain.Side;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PostingServiceIT extends IntegrationTest {
    @Autowired
    AccountService accounts;

    @Autowired
    PostingService postings;

    UUID tenant;
    UUID bank;
    UUID revenue;
    UUID wallet;

    @BeforeEach
    void setUp() {
        tenant = UUID.randomUUID();
        bank = account(accounts, tenant, "1000-bank", AccountType.ASSET, true).id();
        revenue = account(accounts, tenant, "4000-sales", AccountType.REVENUE, true)
                .id();
        wallet = account(accounts, tenant, "2000-wallet", AccountType.LIABILITY, false)
                .id();
    }

    long balance(UUID account) {
        return accounts.get(tenant, account).balanceMinor();
    }

    @Test
    void postsAMultiLegEntryAndUpdatesEveryBalance() {
        var gst = account(accounts, tenant, "2100-gst", AccountType.LIABILITY, true)
                .id();
        var sale = new EntryDraft(
                "sale with GST",
                TODAY,
                List.of(
                        new PostingLine(bank, Side.DEBIT, Money.of("118.00", "INR")),
                        new PostingLine(revenue, Side.CREDIT, Money.of("100.00", "INR")),
                        new PostingLine(gst, Side.CREDIT, Money.of("18.00", "INR"))));
        assertThat(postings.post(tenant, "sale-1", sale)).isInstanceOf(PostingResult.Posted.class);
        assertThat(balance(bank)).isEqualTo(11800);
        assertThat(balance(revenue)).isEqualTo(-10000);
        assertThat(balance(gst)).isEqualTo(-1800);
    }

    @Test
    void aRetriedPostWithTheSameKeyReturnsTheOriginalAndPostsNothingNew() {
        var first = postings.post(tenant, "k-1", transfer(revenue, bank, "50.00"));
        var again = postings.post(tenant, "k-1", transfer(revenue, bank, "50.00"));
        assertThat(again).isInstanceOf(PostingResult.Replayed.class);
        assertThat(again.entryId()).isEqualTo(first.entryId());
        assertThat(balance(bank)).isEqualTo(5000);
        assertThat(adminJdbc()
                        .queryForObject("SELECT count(*) FROM journal_entries WHERE tenant_id = ?", Long.class, tenant))
                .isEqualTo(1);
    }

    @Test
    void theSameKeyWithADifferentRequestIsRefused() {
        postings.post(tenant, "k-2", transfer(revenue, bank, "50.00"));
        assertThatThrownBy(() -> postings.post(tenant, "k-2", transfer(revenue, bank, "51.00")))
                .isInstanceOf(LedgerException.IdempotencyConflict.class);
    }

    @Test
    void aReversalRestoresBalancesAndCanHappenOnlyOnce() {
        var entry =
                postings.post(tenant, "sale", transfer(revenue, bank, "75.00")).entryId();
        var rev = postings.reverse(tenant, entry, "undo-sale", TODAY);
        assertThat(rev).isInstanceOf(PostingResult.Posted.class);
        assertThat(balance(bank)).isZero();
        assertThat(balance(revenue)).isZero();
        assertThat(postings.reverse(tenant, entry, "undo-sale", TODAY)).isInstanceOf(PostingResult.Replayed.class);
        assertThatThrownBy(() -> postings.reverse(tenant, entry, "undo-again", TODAY))
                .isInstanceOf(LedgerException.AlreadyReversed.class);
        assertThat(adminJdbc()
                        .queryForObject(
                                "SELECT reverses_entry_id FROM journal_entries WHERE id = ?",
                                UUID.class,
                                rev.entryId()))
                .isEqualTo(entry);
    }

    @Test
    void refusesToOverdrawAnAccountThatDoesNotAllowNegativeBalances() {
        // Customer tops up 10: debit bank, credit the wallet liability (we now owe them 10).
        postings.post(tenant, "top-up", transfer(wallet, bank, "10.00"));
        // Spending 10.01 debits the wallet by more than we owe: its natural balance would be negative.
        assertThatThrownBy(() -> postings.post(tenant, "spend", transfer(revenue, wallet, "10.01")))
                .isInstanceOf(LedgerException.InsufficientFunds.class);
        assertThat(balance(wallet)).isEqualTo(-1000);
    }

    @Test
    void refusesUnknownAccountsAndCurrencyMismatches() {
        assertThatThrownBy(() -> postings.post(tenant, "x", transfer(UUID.randomUUID(), bank, "1.00")))
                .isInstanceOf(LedgerException.NotFound.class);
        var usd = accounts.create(tenant, "1010-usd", "USD bank", AccountType.ASSET, "USD", true)
                .id();
        assertThatThrownBy(() -> postings.post(tenant, "y", transfer(revenue, usd, "1.00")))
                .isInstanceOf(LedgerException.CurrencyMismatch.class);
    }
}

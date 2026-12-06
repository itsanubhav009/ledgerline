package dev.anubhav.ledgerline;

import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.domain.EntryDraft;
import dev.anubhav.ledgerline.domain.Money;
import dev.anubhav.ledgerline.domain.PostingLine;
import dev.anubhav.ledgerline.domain.Side;
import dev.anubhav.ledgerline.persistence.AccountEntity;
import dev.anubhav.ledgerline.service.AccountService;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Each test makes its own tenant, so tests never see each other's rows and need no cleanup. */
public final class Fixtures {
    private Fixtures() {}

    public static final LocalDate TODAY = LocalDate.of(2026, 12, 6);

    public static AccountEntity account(AccountService svc, UUID tenant, String code, AccountType type, boolean neg) {
        return svc.create(tenant, code, code, type, "INR", neg);
    }

    public static EntryDraft transfer(UUID from, UUID to, String amount) {
        return new EntryDraft(
                "transfer " + amount,
                TODAY,
                List.of(
                        new PostingLine(to, Side.DEBIT, Money.of(amount, "INR")),
                        new PostingLine(from, Side.CREDIT, Money.of(amount, "INR"))));
    }
}

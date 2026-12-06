package dev.anubhav.ledgerline.domain;

import java.util.Objects;
import java.util.UUID;

/** One leg of an entry: debit or credit a positive amount to one account. */
public record PostingLine(UUID accountId, Side side, Money amount) {

    public PostingLine {
        Objects.requireNonNull(accountId, "accountId");
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive()) {
            throw new IllegalArgumentException("posting amounts are positive; the side gives the direction");
        }
    }

    public long signedMinor() {
        return side.signed(amount.minor());
    }
}

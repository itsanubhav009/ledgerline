package dev.anubhav.ledgerline.domain;

public enum Side {
    DEBIT,
    CREDIT;

    /** Stored sign: debits are positive, credits negative, so a balanced entry sums to zero. */
    public long signed(long positiveMinor) {
        return this == DEBIT ? positiveMinor : Math.negateExact(positiveMinor);
    }
}

package dev.anubhav.ledgerline.domain;

/**
 * The five account types and the side on which each normally carries its balance.
 * Assets and expenses grow with debits; liabilities, equity and revenue grow with credits.
 */
public enum AccountType {
    ASSET(Side.DEBIT),
    EXPENSE(Side.DEBIT),
    LIABILITY(Side.CREDIT),
    EQUITY(Side.CREDIT),
    REVENUE(Side.CREDIT);

    private final Side normalSide;

    AccountType(Side normalSide) {
        this.normalSide = normalSide;
    }

    public Side normalSide() {
        return normalSide;
    }

    /**
     * Converts a raw balance (debits positive) to the natural balance a person reads: positive
     * when the account holds what it normally holds (cash in an asset, money owed in a liability).
     */
    public long naturalBalance(long rawMinor) {
        return normalSide == Side.DEBIT ? rawMinor : Math.negateExact(rawMinor);
    }
}

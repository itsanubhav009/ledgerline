package dev.anubhav.ledgerline.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * An amount of one currency, held as a whole number of minor units (paise, cents).
 *
 * <p>There is deliberately no way to build a Money from a {@code double} or {@code float}:
 * binary floating point cannot represent 0.10 exactly, so 0.10 + 0.20 would not be 0.30.
 * Amounts enter as decimal strings or BigDecimal and must already fit the currency's scale;
 * nothing is ever rounded silently.
 */
public record Money(long minor, Currency currency) {

    public Money {
        Objects.requireNonNull(currency, "currency");
    }

    public static Money of(String decimal, String currencyCode) {
        return of(new BigDecimal(decimal), Currency.getInstance(currencyCode));
    }

    /** Throws if the amount has more decimal places than the currency allows (e.g. 1.005 INR). */
    public static Money of(BigDecimal amount, Currency currency) {
        int scale = currency.getDefaultFractionDigits();
        BigDecimal exact;
        try {
            exact = amount.setScale(scale, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException(
                    amount.toPlainString() + " has more than " + scale + " decimal places for " + currency, e);
        }
        return new Money(exact.unscaledValue().longValueExact(), currency);
    }

    public static Money zero(Currency currency) {
        return new Money(0, currency);
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return new Money(Math.addExact(minor, other.minor), currency);
    }

    public Money negate() {
        return new Money(Math.negateExact(minor), currency);
    }

    public boolean isPositive() {
        return minor > 0;
    }

    public BigDecimal toDecimal() {
        return BigDecimal.valueOf(minor, currency.getDefaultFractionDigits());
    }

    private void requireSameCurrency(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("cannot combine " + currency + " and " + other.currency);
        }
    }

    @Override
    public String toString() {
        return toDecimal().toPlainString() + " " + currency.getCurrencyCode();
    }
}

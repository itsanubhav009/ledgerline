package dev.anubhav.ledgerline.domain;

/**
 * Business-rule failures, mapped to RFC 9457 problem responses by the API layer. Sealed, so
 * the exception handler's switch over them is checked by the compiler: adding a new kind
 * without deciding its HTTP status does not compile.
 */
public abstract sealed class LedgerException extends RuntimeException
        permits UnbalancedEntryException,
                LedgerException.NotFound,
                LedgerException.InsufficientFunds,
                LedgerException.IdempotencyConflict,
                LedgerException.AlreadyReversed,
                LedgerException.PeriodClosed,
                LedgerException.CurrencyMismatch {

    protected LedgerException(String message) {
        super(message);
    }

    public static final class NotFound extends LedgerException {
        public NotFound(String what) {
            super(what + " not found");
        }
    }

    public static final class InsufficientFunds extends LedgerException {
        public InsufficientFunds(String account) {
            super("account " + account + " would go below zero and does not allow a negative balance");
        }
    }

    public static final class IdempotencyConflict extends LedgerException {
        public IdempotencyConflict(String key) {
            super("idempotency key " + key + " was already used with a different request");
        }
    }

    public static final class AlreadyReversed extends LedgerException {
        public AlreadyReversed(String entry) {
            super("entry " + entry + " has already been reversed");
        }
    }

    public static final class PeriodClosed extends LedgerException {
        public PeriodClosed(String period) {
            super("period " + period + " is closed");
        }
    }

    public static final class CurrencyMismatch extends LedgerException {
        public CurrencyMismatch(String detail) {
            super(detail);
        }
    }
}

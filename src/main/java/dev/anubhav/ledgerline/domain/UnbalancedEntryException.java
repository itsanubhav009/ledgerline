package dev.anubhav.ledgerline.domain;

public final class UnbalancedEntryException extends LedgerException {
    public UnbalancedEntryException(String message) {
        super(message);
    }
}

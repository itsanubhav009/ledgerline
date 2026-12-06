package dev.anubhav.ledgerline.persistence;

import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.domain.LedgerException;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.util.UUID;

/**
 * An account and its cached balance.
 *
 * <p>{@code @Version} turns every balance change into {@code UPDATE ... WHERE version = ?}.
 * If another transaction changed the row since it was read, zero rows match, Hibernate throws
 * an optimistic-lock exception, and the whole posting is retried from fresh data. That is what
 * makes a lost update impossible without holding a lock while the transaction runs.
 */
@Entity
@Table(name = "accounts")
public class AccountEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false, updatable = false)
    private UUID tenantId;

    @Column(nullable = false, updatable = false)
    private String code;

    @Column(nullable = false)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private AccountType type;

    @Column(nullable = false, updatable = false, length = 3)
    private String currency;

    @Column(name = "allow_negative", nullable = false)
    private boolean allowNegative;

    @Column(name = "balance_minor", nullable = false)
    private long balanceMinor;

    @Version
    private long version;

    protected AccountEntity() {} // for JPA

    public AccountEntity(
            UUID id,
            UUID tenantId,
            String code,
            String name,
            AccountType type,
            String currency,
            boolean allowNegative) {
        this.id = id;
        this.tenantId = tenantId;
        this.code = code;
        this.name = name;
        this.type = type;
        this.currency = currency;
        this.allowNegative = allowNegative;
    }

    /** Applies a signed amount (debits positive). Refuses to take a no-negative account below zero. */
    public void apply(long signedMinor) {
        long next = Math.addExact(balanceMinor, signedMinor);
        if (!allowNegative && type.naturalBalance(next) < 0) {
            throw new LedgerException.InsufficientFunds(code);
        }
        balanceMinor = next;
    }

    public UUID id() {
        return id;
    }

    public UUID tenantId() {
        return tenantId;
    }

    public String code() {
        return code;
    }

    public String name() {
        return name;
    }

    public AccountType type() {
        return type;
    }

    public String currency() {
        return currency;
    }

    public boolean allowNegative() {
        return allowNegative;
    }

    public long balanceMinor() {
        return balanceMinor;
    }

    public long version() {
        return version;
    }
}

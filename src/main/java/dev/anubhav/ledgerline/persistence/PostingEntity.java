package dev.anubhav.ledgerline.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/**
 * One leg of a journal entry. Plain id columns rather than JPA associations: the database's
 * composite foreign keys (tenant, entry) and (tenant, account, currency) are the real links,
 * and keeping them as columns keeps Hibernate's insert order exactly the persist order.
 */
@Entity
@Immutable
@Table(name = "postings")
public class PostingEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "entry_id", nullable = false)
    private UUID entryId;

    @Column(name = "account_id", nullable = false)
    private UUID accountId;

    @Column(name = "amount_minor", nullable = false)
    private long amountMinor;

    @Column(nullable = false, length = 3)
    private String currency;

    protected PostingEntity() {}

    public PostingEntity(UUID tenantId, UUID entryId, UUID accountId, long amountMinor, String currency) {
        this.tenantId = tenantId;
        this.entryId = entryId;
        this.accountId = accountId;
        this.amountMinor = amountMinor;
        this.currency = currency;
    }

    public UUID entryId() {
        return entryId;
    }

    public UUID accountId() {
        return accountId;
    }

    public long amountMinor() {
        return amountMinor;
    }

    public String currency() {
        return currency;
    }
}

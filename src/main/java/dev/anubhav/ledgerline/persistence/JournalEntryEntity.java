package dev.anubhav.ledgerline.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.hibernate.annotations.Immutable;

/** Hibernate never issues UPDATEs for an {@code @Immutable} entity; the database would refuse them anyway. */
@Entity
@Immutable
@Table(name = "journal_entries")
public class JournalEntryEntity {

    @Id
    private UUID id;

    @Column(name = "tenant_id", nullable = false)
    private UUID tenantId;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "request_hash", nullable = false)
    private String requestHash;

    @Column(nullable = false)
    private String description;

    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    @Column(name = "reverses_entry_id")
    private UUID reversesEntryId;

    protected JournalEntryEntity() {}

    public JournalEntryEntity(
            UUID id,
            UUID tenantId,
            String idempotencyKey,
            String requestHash,
            String description,
            LocalDate effectiveDate,
            Instant postedAt,
            UUID reversesEntryId) {
        this.id = id;
        this.tenantId = tenantId;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.description = description;
        this.effectiveDate = effectiveDate;
        this.postedAt = postedAt;
        this.reversesEntryId = reversesEntryId;
    }

    public UUID id() {
        return id;
    }

    public UUID tenantId() {
        return tenantId;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public String requestHash() {
        return requestHash;
    }

    public String description() {
        return description;
    }

    public LocalDate effectiveDate() {
        return effectiveDate;
    }

    public Instant postedAt() {
        return postedAt;
    }

    public UUID reversesEntryId() {
        return reversesEntryId;
    }
}

package dev.anubhav.ledgerline.persistence;

import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface JournalEntryRepository extends JpaRepository<JournalEntryEntity, UUID> {
    Optional<JournalEntryEntity> findByIdempotencyKey(String idempotencyKey);

    boolean existsByReversesEntryId(UUID reversesEntryId);
}

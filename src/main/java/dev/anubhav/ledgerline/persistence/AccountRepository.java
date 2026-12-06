package dev.anubhav.ledgerline.persistence;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AccountRepository extends JpaRepository<AccountEntity, UUID> {
    /** Sorted by id so concurrent multi-account postings update rows in the same order. */
    List<AccountEntity> findAllByIdInOrderByIdAsc(Collection<UUID> ids);
}

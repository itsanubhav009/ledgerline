package dev.anubhav.ledgerline.persistence;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PostingRepository extends JpaRepository<PostingEntity, Long> {
    List<PostingEntity> findByEntryIdOrderByIdAsc(UUID entryId);
}

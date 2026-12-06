package dev.anubhav.ledgerline.service;

import dev.anubhav.ledgerline.domain.LedgerException;
import dev.anubhav.ledgerline.persistence.JournalEntryEntity;
import dev.anubhav.ledgerline.persistence.JournalEntryRepository;
import dev.anubhav.ledgerline.persistence.PostingEntity;
import dev.anubhav.ledgerline.persistence.PostingRepository;
import dev.anubhav.ledgerline.persistence.TenantSession;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class EntryQueryService {
    private final TenantSession tenant;
    private final JournalEntryRepository entries;
    private final PostingRepository postings;

    public EntryQueryService(TenantSession tenant, JournalEntryRepository entries, PostingRepository postings) {
        this.tenant = tenant;
        this.entries = entries;
        this.postings = postings;
    }

    public record EntryView(JournalEntryEntity entry, List<PostingEntity> postings) {}

    @Transactional(readOnly = true)
    public EntryView get(UUID tenantId, UUID entryId) {
        tenant.bind(tenantId);
        JournalEntryEntity e =
                entries.findById(entryId).orElseThrow(() -> new LedgerException.NotFound("entry " + entryId));
        return new EntryView(e, postings.findByEntryIdOrderByIdAsc(entryId));
    }
}

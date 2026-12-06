package dev.anubhav.ledgerline.service;

import dev.anubhav.ledgerline.domain.EntryDraft;
import dev.anubhav.ledgerline.domain.LedgerException;
import dev.anubhav.ledgerline.domain.Money;
import dev.anubhav.ledgerline.domain.PostingLine;
import dev.anubhav.ledgerline.domain.PostingResult;
import dev.anubhav.ledgerline.domain.Side;
import dev.anubhav.ledgerline.persistence.AccountEntity;
import dev.anubhav.ledgerline.persistence.AccountRepository;
import dev.anubhav.ledgerline.persistence.JournalEntryEntity;
import dev.anubhav.ledgerline.persistence.JournalEntryRepository;
import dev.anubhav.ledgerline.persistence.PostingEntity;
import dev.anubhav.ledgerline.persistence.PostingRepository;
import dev.anubhav.ledgerline.persistence.TenantSession;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Posts journal entries. Each attempt is one transaction: bind the tenant, check the
 * idempotency key, load the accounts, apply the amounts, insert the entry and its postings.
 * The transaction is retried, from scratch, when it loses an optimistic-lock race, hits a
 * deadlock, or loses an idempotency-key race; every other failure goes straight to the caller.
 */
@Service
public class PostingService {
    private static final Logger log = LoggerFactory.getLogger(PostingService.class);
    static final int MAX_ATTEMPTS = 12;

    private final TransactionTemplate tx;
    private final TenantSession tenant;
    private final AccountRepository accounts;
    private final JournalEntryRepository entries;
    private final PostingRepository postings;
    private final Clock clock;
    private final Counter posted;
    private final Counter replayed;
    private final MeterRegistry meters;
    private final ClosedPeriods closedPeriods;

    public PostingService(
            PlatformTransactionManager txManager,
            TenantSession tenant,
            AccountRepository accounts,
            JournalEntryRepository entries,
            PostingRepository postings,
            Clock clock,
            MeterRegistry meters,
            ClosedPeriods closedPeriods) {
        // Explicit transaction boundaries rather than @Transactional: the retry loop must sit
        // OUTSIDE the transaction, because a transaction that lost a race cannot be continued,
        // only rolled back and started again with fresh reads.
        this.tx = new TransactionTemplate(txManager);
        this.tenant = tenant;
        this.accounts = accounts;
        this.entries = entries;
        this.postings = postings;
        this.clock = clock;
        this.meters = meters;
        this.closedPeriods = closedPeriods;
        this.posted = meters.counter("ledger.entries", "result", "posted");
        this.replayed = meters.counter("ledger.entries", "result", "replayed");
    }

    public PostingResult post(UUID tenantId, String idempotencyKey, EntryDraft draft) {
        return withRetry(() -> postOnce(tenantId, idempotencyKey, draft, null));
    }

    /** Corrects an entry by posting its mirror image, linked to it. History is never edited. */
    public PostingResult reverse(UUID tenantId, UUID entryId, String idempotencyKey, LocalDate effectiveDate) {
        return withRetry(() -> tx.execute(status -> {
            tenant.bind(tenantId);
            JournalEntryEntity original =
                    entries.findById(entryId).orElseThrow(() -> new LedgerException.NotFound("entry " + entryId));
            var existing = entries.findByIdempotencyKey(idempotencyKey);
            if (existing.isEmpty() && entries.existsByReversesEntryId(entryId)) {
                throw new LedgerException.AlreadyReversed(entryId.toString());
            }
            List<PostingLine> lines = postings.findByEntryIdOrderByIdAsc(entryId).stream()
                    .map(p -> new PostingLine(
                            p.accountId(),
                            p.amountMinor() > 0 ? Side.DEBIT : Side.CREDIT,
                            new Money(Math.abs(p.amountMinor()), java.util.Currency.getInstance(p.currency()))))
                    .toList();
            EntryDraft reversal = EntryDraft.reversalOf("Reversal of: " + original.description(), effectiveDate, lines);
            return postInTransaction(tenantId, idempotencyKey, reversal, entryId);
        }));
    }

    private PostingResult postOnce(UUID tenantId, String idempotencyKey, EntryDraft draft, UUID reverses) {
        return tx.execute(status -> {
            tenant.bind(tenantId);
            return postInTransaction(tenantId, idempotencyKey, draft, reverses);
        });
    }

    private PostingResult postInTransaction(UUID tenantId, String idempotencyKey, EntryDraft draft, UUID reverses) {
        String hash = requestHash(draft, reverses);
        // Checked here for a clear error; the database trigger is the guarantee.
        if (closedPeriods.isClosed(java.time.YearMonth.from(draft.effectiveDate()))) {
            throw new LedgerException.PeriodClosed(
                    java.time.YearMonth.from(draft.effectiveDate()).toString());
        }
        var existing = entries.findByIdempotencyKey(idempotencyKey);
        if (existing.isPresent()) {
            if (!existing.get().requestHash().equals(hash)) {
                throw new LedgerException.IdempotencyConflict(idempotencyKey);
            }
            replayed.increment();
            return new PostingResult.Replayed(existing.get().id());
        }

        // Net each account's change first, then apply once per account, in id order.
        Map<UUID, Long> net = new TreeMap<>();
        for (PostingLine line : draft.lines()) {
            net.merge(line.accountId(), line.signedMinor(), Math::addExact);
        }
        List<AccountEntity> touched = accounts.findAllByIdInOrderByIdAsc(net.keySet());
        if (touched.size() != net.size()) {
            throw new LedgerException.NotFound("one or more accounts in this entry");
        }
        Map<UUID, AccountEntity> byId = new TreeMap<>();
        touched.forEach(a -> byId.put(a.id(), a));
        for (PostingLine line : draft.lines()) {
            String accountCurrency = byId.get(line.accountId()).currency();
            if (!accountCurrency.equals(line.amount().currency().getCurrencyCode())) {
                throw new LedgerException.CurrencyMismatch(
                        "account " + byId.get(line.accountId()).code() + " is in " + accountCurrency
                                + ", posting is in " + line.amount().currency());
            }
        }
        net.forEach((id, delta) -> byId.get(id).apply(delta));

        UUID entryId = UUID.randomUUID();
        entries.save(new JournalEntryEntity(
                entryId,
                tenantId,
                idempotencyKey,
                hash,
                draft.description(),
                draft.effectiveDate(),
                Instant.now(clock),
                reverses));
        for (PostingLine line : draft.lines()) {
            postings.save(new PostingEntity(
                    tenantId,
                    entryId,
                    line.accountId(),
                    line.signedMinor(),
                    line.amount().currency().getCurrencyCode()));
        }
        // Flush now so a version conflict surfaces inside this attempt, not at commit time.
        entries.flush();
        posted.increment();
        return new PostingResult.Posted(entryId);
    }

    /**
     * Retries on contention with exponential backoff and full jitter (a random wait between
     * zero and the cap), which spreads retrying threads out instead of having them collide again.
     */
    private PostingResult withRetry(java.util.function.Supplier<PostingResult> attempt) {
        for (int i = 1; ; i++) {
            try {
                return attempt.get();
            } catch (ObjectOptimisticLockingFailureException | CannotAcquireLockException e) {
                retry(i, e instanceof CannotAcquireLockException ? "deadlock" : "version_conflict");
            } catch (DataIntegrityViolationException e) {
                if (!isIdempotencyKeyRace(e)) {
                    throw e;
                }
                // Another request with the same key committed first. Retry: the lookup now
                // finds that entry and returns it as a replay.
                retry(i, "idempotency_race");
            }
        }
    }

    private void retry(int attempt, String reason) {
        meters.counter("ledger.posting.retries", "reason", reason).increment();
        if (attempt >= MAX_ATTEMPTS) {
            throw new ContentionException(attempt, reason);
        }
        long capMs = Math.min(200, 2L << attempt);
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(capMs + 1));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ContentionException(attempt, "interrupted");
        }
        log.debug("retrying posting: attempt={} reason={}", attempt, reason);
    }

    private static boolean isIdempotencyKeyRace(DataIntegrityViolationException e) {
        String msg = String.valueOf(e.getMostSpecificCause().getMessage());
        return msg.contains("journal_entries_tenant_id_idempotency_key_key")
                || msg.contains("journal_entries_reverses_entry_id_key");
    }

    /** Same key + same request = replay. Same key + different request = conflict (HTTP 422). */
    static String requestHash(EntryDraft draft, UUID reverses) {
        var sb = new StringBuilder()
                .append(draft.description())
                .append('|')
                .append(draft.effectiveDate())
                .append('|')
                .append(reverses);
        for (PostingLine l : draft.lines()) {
            sb.append('|')
                    .append(l.accountId())
                    .append(':')
                    .append(l.signedMinor())
                    .append(':')
                    .append(l.amount().currency());
        }
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(sb.toString().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Gave up after MAX_ATTEMPTS: surfaced as HTTP 503 so the client retries later. */
    public static final class ContentionException extends RuntimeException {
        public ContentionException(int attempts, String reason) {
            super("gave up after " + attempts + " attempts (" + reason + ")");
        }
    }
}

package dev.anubhav.ledgerline.domain;

import java.time.LocalDate;
import java.util.Currency;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A journal entry before it is posted. The constructor is the first of two balance checks:
 * debits must equal credits in every currency. The second is the database's deferred
 * constraint trigger, which catches anything that reaches it some other way.
 */
public record EntryDraft(String description, LocalDate effectiveDate, List<PostingLine> lines) {

    public EntryDraft {
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(effectiveDate, "effectiveDate");
        lines = List.copyOf(lines);
        if (lines.size() < 2) {
            throw new UnbalancedEntryException("an entry needs at least two postings, got " + lines.size());
        }
        Map<Currency, Long> totals = new HashMap<>();
        for (PostingLine line : lines) {
            totals.merge(line.amount().currency(), line.signedMinor(), Math::addExact);
        }
        totals.forEach((currency, total) -> {
            if (total != 0) {
                throw new UnbalancedEntryException(
                        "debits and credits differ by " + new Money(total, currency) + " in " + currency);
            }
        });
    }

    /** The mirror image of an entry: every debit becomes a credit and vice versa. */
    public static EntryDraft reversalOf(String description, LocalDate effectiveDate, List<PostingLine> original) {
        return new EntryDraft(
                description,
                effectiveDate,
                original.stream()
                        .map(l -> new PostingLine(
                                l.accountId(), l.side() == Side.DEBIT ? Side.CREDIT : Side.DEBIT, l.amount()))
                        .toList());
    }
}

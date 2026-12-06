package dev.anubhav.ledgerline.domain;

import java.util.UUID;

/**
 * What a POST of an entry did. A retried request with the same idempotency key is a
 * Replayed, not an error: the client gets the original entry back and nothing new is posted.
 */
public sealed interface PostingResult permits PostingResult.Posted, PostingResult.Replayed {
    UUID entryId();

    record Posted(UUID entryId) implements PostingResult {}

    record Replayed(UUID entryId) implements PostingResult {}
}

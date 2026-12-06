# Error types

Every error is an RFC 9457 problem document (`application/problem+json`). The `type` URI points at
one of the sections below; `title` is the same name.

## notfound
404. The account or entry does not exist **for your tenant**. Another tenant's id is
indistinguishable from an id that does not exist.

## unbalancedentryexception
422. Debits and credits differ in at least one currency, or the entry has fewer than two lines.

## insufficientfunds
422. The entry would take an account that does not allow negative balances below zero.

## currencymismatch
422. A line's currency differs from its account's currency.

## idempotencyconflict
422. This `Idempotency-Key` was already used for a different request. Use a new key for a new request.

## alreadyreversed
409. The entry has already been reversed. An entry can be reversed once.

## periodclosed
409. The entry's effective date falls in a closed month.

## contention
503 with `Retry-After: 1`. The entry lost too many optimistic-lock races in a row. Nothing was posted;
retry with the **same** `Idempotency-Key`.

## badrequest
400. A malformed request: invalid JSON, a failed field validation, a missing `Idempotency-Key`, or
`from` after `to`.

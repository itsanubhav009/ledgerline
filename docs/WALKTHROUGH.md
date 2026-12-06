# Ledgerline walkthrough

About 30 minutes, top to bottom. Each phase covers four things: the problem, the code that
solves it, why it beat the two obvious alternatives, and what breaks without it. Java and
Spring idioms are explained where they first appear.

The one idea: **every rule that protects money is enforced by Postgres, and the Java code
enforces it again to give good error messages.** If the service has a bug, or someone opens
`psql`, the books still cannot be unbalanced, edited, or read across tenants.

---

## P0: Scaffold

Spring Boot **4.2** on Java 21. The brief said 3.3, but the 3.x line is past open-source
support and Spring Initializr no longer generates it. Gradle Kotlin DSL (`build.gradle.kts`),
Spotless with Palantir Java Format, JaCoCo, and CI that runs every integration test against
Postgres 16 in Testcontainers.

**Two database logins** (`application.yml`): Flyway migrates as the schema owner, and the
application connects as `ledgerline_app`. That split matters in P2.

---

## P1: Domain model (no Spring, no database)

`src/main/java/dev/anubhav/ledgerline/domain/`

- **`Money`** is a `record` holding `long minor` and a `Currency`. A record is an immutable
  class whose constructor, accessors, `equals` and `hashCode` the compiler writes for you.
  There's no constructor or method taking a `double`. `MoneyTest` enforces that by
  reflection, because `0.10 + 0.20 != 0.30` in binary floating point. Amounts with more
  decimals than the currency allows (`1.005 INR`) are rejected, not rounded.
  - Alternative: `BigDecimal` everywhere. It's correct, but it's easy to compare with
    `equals`, which is scale-sensitive (`1.0` ≠ `1.00`).
  - Alternative: `double`. It's wrong.
- **`EntryDraft`** rejects an entry that doesn't balance **per currency**: 100 INR against
  100 USD sums to zero but isn't balanced.
- **`LedgerException` is `sealed`**: only the listed subclasses may extend it. The API's
  `switch` over it (`ProblemHandler`) is therefore checked for exhaustiveness. Add a new
  error kind without deciding its HTTP status, and the code won't compile.
- **`PostingResult` is sealed too**: `Posted` or `Replayed`. The controller switches on it
  to choose 201 or 200.

---

## P2: The schema is the last line of defence

`src/main/resources/db/migration/`

- **Balance (I1).** `check_entry_balanced` runs as a **deferred constraint trigger**
  (`V1:97`, `:100`), so it runs at `COMMIT`, not after each insert. An entry's postings are
  inserted one at a time, and only the complete set can balance.
  - Alternative: a `CHECK` constraint. It sees one row, never the sum across rows.
  - Alternative: Java only. It's bypassed by any other writer.
- **Composite foreign keys** (`V1:55`): `(tenant_id, account_id, currency)` references
  `accounts (tenant_id, id, currency)`. A posting physically can't reference another
  tenant's account, or use a currency different from its account's.
- **Immutability (I3).** `UPDATE`/`DELETE` on the journal is rejected twice: the app role
  isn't granted it, and a trigger (`V1:112`) refuses it even for the owner.
- **Tenant isolation (I4).** `V2` enables and **forces** row-level security on every table.
  The policy compares `tenant_id` with `current_setting('app.tenant_id')`.
  `ledgerline_app` is `NOSUPERUSER NOBYPASSRLS` (`V2:9`), because superusers and table
  owners skip RLS unless it's forced. Testing as a superuser would pass for the wrong
  reason, so the tests connect as the real app role.
- **`TenantSession.bind`** runs `set_config('app.tenant_id', ?, true)`. The `true` makes
  the setting transaction-local, so a pooled connection can't carry one request's tenant
  into the next. If a code path forgets to bind, the setting is NULL, the policies match
  nothing, and the request sees **nothing**: it fails closed.

`DatabaseRulesIT` attacks all of this with raw SQL as `ledgerline_app`.

---

## P3: Posting

`service/PostingService.java`

One attempt is one transaction:
1. Bind the tenant.
2. Look up the idempotency key (`:124`).
3. Net each account's change (`TreeMap`, `:134`, so accounts are processed in id order).
4. Apply the changes.
5. Insert the entry and its postings.
6. `flush()` (`:173`), so a version conflict surfaces now rather than at commit.

**Why `TransactionTemplate`, not `@Transactional`.** `@Transactional` makes Spring wrap the
bean in a proxy that opens a transaction around the method. A lost race can't be continued,
only rolled back and restarted with fresh reads. So the retry loop (`withRetry`, `:182`)
must sit *outside* the transaction, which the explicit template makes visible.

**Idempotency (I5).**
- Same key and same request hash: return the original (`Replayed`), post nothing.
- Same key and a different request: 422.
- Two requests with the same key at the same instant: one insert wins the
  `UNIQUE (tenant_id, idempotency_key)` race (`V1:40`). The loser's retry finds the winner
  and replays it.

**Reversals** post the mirror image with `reverses_entry_id` set. `UNIQUE` on that column
(`V1:38`) means an entry can be reversed only once.

---

## P4: Concurrency (I2)

`AccountEntity` has `@Version` (`:51`). Hibernate turns every balance update into
`UPDATE accounts SET balance_minor = ?, version = version + 1 WHERE id = ? AND version = ?`.
If another transaction got there first, zero rows match. Hibernate throws, and the posting is
retried with exponential backoff plus **full jitter** (a random wait up to the cap), which
spreads colliding threads apart.

`ConcurrencyIT` runs 150 concurrent 1.00 spends against 100.00: exactly 100 post, 50 are
refused, and the balance is exactly 0. **The control test matters as much:** the same race
through a naive read-modify-write ends at 300 to 600 instead of 10,000. Without the control,
the main test might be passing only because the threads never actually overlapped.

- Alternative: `SELECT ... FOR UPDATE` (pessimistic locking). It holds the row while the
  transaction runs. It's simpler under heavy contention on one account, but every reader of
  that row waits. Optimistic locking costs nothing when transactions don't collide, which is
  the common case for a ledger with many accounts. On one very hot account, it degrades into
  retries: see INTERVIEW Q11.

---

## P5: API

- REST controllers take the tenant **only** from the verified JWT (`@AuthenticationPrincipal Jwt`),
  never from the URL or body.
- Bean Validation (`@Valid`, `@NotBlank`...) runs before the method.
- Errors are RFC 9457 problem documents.
- No `PUT`/`PATCH`/`DELETE` exists anywhere, and `ApiShapeIT` asserts it.
- The OpenAPI document is generated from the code and committed in `docs/openapi.json`.
  The test fails if the code drifts from the committed contract.

**GraphQL** serves read-only statements and trial balances over the same services.
GraphQL earns its place for reads whose shape varies by client: a statement with or without
its lines, or several accounts in one round trip. It doesn't earn it for writes, where REST's
status codes and an `Idempotency-Key` header express replay semantics naturally.

---

## P6: Reports in SQL

`ReportService` computes running balances with
`sum(amount) OVER (ORDER BY effective_date, posted_at, id)` (`:79`), starting from an
opening-balance query. Both run inside one `REPEATABLE READ` transaction, so they see the
same snapshot.

- Alternative: load postings into Java and loop. That ships an account's whole history
  over the network to return one page, and the opening balance and the lines could be
  read at different moments.

Period close inserts into `closed_periods`, and a trigger refuses later entries dated inside it.

---

## P7: Operations

- Request and tenant ids go into the logging MDC (mapped diagnostic context), so every log
  line carries them, and logs are ECS JSON.
- Micrometer exports Prometheus metrics, including `ledger_posting_retries_total` by reason.
- Actuator provides liveness and readiness probes.
- The Dockerfile copies the built jar, splits it into layers, and runs it on Alpine with a
  **jlink-trimmed** Java runtime as a non-root user: **112.6 MB**.
- `./gradlew smokeTest` builds that exact image and runs it against Postgres in CI.

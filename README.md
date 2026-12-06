# Ledgerline

A multi-tenant **double-entry ledger** in Java 21 and Spring Boot 4.2 on PostgreSQL 16.
Accounts, journal entries, balances, statements and period close, with money correct under
concurrency. Every rule that protects money is enforced **in the database**, then again in
Java for good error messages, so a bug in the service or a person with `psql` still can't
unbalance, rewrite, or cross-read the books.

## Invariants and their tests

| | Invariant | Enforced by | Proven by |
|---|---|---|---|
| I1 | Every entry balances (per currency) | deferred constraint trigger at COMMIT | raw-SQL unbalanced insert is rejected (`DatabaseRulesIT`) |
| I2 | No lost updates | `@Version` optimistic locking + retry with jitter | 150 concurrent spends vs 100.00 → exactly 100 post, balance 0; a naive control loses 94% of updates (`ConcurrencyIT`) |
| I3 | Immutable journal | no grants + triggers; corrections are linked reversals; no PUT/PATCH/DELETE | `DatabaseRulesIT`, `ApiShapeIT` |
| I4 | Tenant isolation | forced row-level security; app role without BYPASSRLS; composite tenant FKs | cross-tenant reads, writes and raw SQL all refused (`TenantIsolationIT`) |
| I5 | Idempotent posting | `Idempotency-Key` + unique index + request hash | replay → 200 same entry; reused key with a new body → 422 |

Money is a whole number of minor units. There's no way to construct it from a `double`
(enforced by a reflection test).

## Run it

```bash
./gradlew test          # needs Docker (Testcontainers), or LEDGERLINE_TEST_JDBC_URL for an existing Postgres
./gradlew bootJar smokeTest   # builds the 112.6 MB image and runs it against Postgres
```

API: REST (OpenAPI committed at [docs/openapi.json](docs/openapi.json), Swagger UI at
`/swagger-ui.html`), read-only GraphQL at `/graphql`, errors as
[RFC 9457 problems](docs/errors.md).

## Read next

[docs/WALKTHROUGH.md](docs/WALKTHROUGH.md) · [docs/INTERVIEW.md](docs/INTERVIEW.md) · [docs/BENCHMARK.md](docs/BENCHMARK.md)

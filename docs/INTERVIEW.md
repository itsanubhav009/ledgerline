# The 15 hardest questions about Ledgerline

Questions 11 to 15 have honest answers that are **limitations**, stated plainly along with
what I'd do next.

---

**1. How do you guarantee every transaction balances?**

Twice. `EntryDraft` refuses an unbalanced entry per currency, so the client gets a clear 422.
The guarantee, though, is the database: a deferred constraint trigger
(`V1__ledger.sql:97` and `:100`) runs at COMMIT and refuses an entry with fewer than two
postings, or whose amounts don't sum to zero per currency. `DatabaseRulesIT` inserts an
unbalanced entry with raw SQL as the application's role, and the commit fails.

**2. Why a *deferred* trigger?**

Postings are inserted one row at a time, and after the first insert the entry is
necessarily unbalanced. A normal row trigger would refuse it. `DEFERRABLE INITIALLY
DEFERRED` postpones the check to commit, when the whole entry exists. A `CHECK` constraint
can't do this at all, because it sees one row.

**3. Walk me through two concurrent transfers from the same account.**

Both read the account at version 7. Both compute new balances. The first flushes
`UPDATE ... WHERE id = ? AND version = 7` and matches one row, so it's now version 8. The
second's identical UPDATE matches zero rows, and Hibernate throws
`ObjectOptimisticLockingFailureException`. The whole transaction rolls back and `withRetry`
(`PostingService.java:182`) restarts it after a jittered backoff. It now reads version 8,
so the balance check sees the first transfer's effect. Nothing is lost and nothing overspends:
150 threads against 100.00 give exactly 100 posts and 50 refusals.

**4. How do you know that test would fail without the locking?**

Because I run the failure. `withoutOptimisticLockingTheSameRaceLosesUpdates` runs the same
race as a naive read-then-write with no version check, and asserts that updates were lost.
Locally it ends at 300 to 600 instead of 10,000. A concurrency test that never sees the bug
it guards against proves nothing.

**5. Why can't two transactions deadlock on a multi-leg entry?**

Changes are netted per account in a `TreeMap`, so accounts are touched in id order, and
`hibernate.order_updates` flushes UPDATEs in primary-key order. Two transactions taking row
locks in the same order can't wait on each other in a cycle. If Postgres still reports a
deadlock, it's retried like a version conflict.

**6. What does the idempotency key protect against, exactly?**

A client times out, doesn't know whether its POST landed, and retries. With the same key and
the same body, it gets the original entry back (200, `Idempotent-Replayed: true`) and nothing
new is posted. With the same key and a different body, it gets 422, because that's a client
bug, not a retry. If two copies arrive at the same instant, `UNIQUE (tenant_id,
idempotency_key)` lets exactly one insert win, and the other's retry finds it.

**7. How is tenant isolation enforced, and why not just a `WHERE tenant_id = ?`?**

A predicate is only as good as the developer who remembers it in every query. Row-level
security puts the predicate in Postgres, for every query, including ones written next year.
Each transaction runs `set_config('app.tenant_id', ?, true)` (`TenantSession.java:24`), and
the policies compare against it. Forgetting the bind fails closed: no rows.

**8. Superusers bypass RLS. How do you know your tests aren't passing because of that?**

The application, and every isolation test, connects as `ledgerline_app`, created
`NOSUPERUSER NOBYPASSRLS` (`V2__tenant_isolation.sql:9`), with `FORCE ROW LEVEL SECURITY` on
every table. The schema owner is used only to *look* at what's really stored.
`TenantIsolationIT` shows that raw SQL as the app role, bound to tenant B, can't see A's
account and can't insert a row claiming to be A's ("row-level security" violation).

**9. How do you make history immutable while still allowing corrections?**

The app role has no UPDATE or DELETE grant on the journal, and a trigger refuses them even
for the owner. A correction is a reversing entry linked by `reverses_entry_id`, which is
`UNIQUE`, so an entry can be reversed once. The API has no PUT/PATCH/DELETE at all, and
`ApiShapeIT` asserts that over every registered mapping.

**10. Why compute running balances in SQL?**

One pass in the database with a window function, from one consistent snapshot (REPEATABLE
READ), returning only the requested range. Doing it in Java means shipping the account's
whole history to the application, and risking an opening balance read at a different moment
from the lines.

---

**11. Limitation: optimistic locking degrades on one hot account.**

Every concurrent posting to the same account collides, so throughput on that account becomes
serial plus retry overhead. Locally, 150 concurrent spends needed about 650 to 700 retries.
On a slower CI runner, one spend exhausted its 12 attempts and returned 503 Contention (the
client retried with the same key, so correctness held, but latency didn't). *With more time:*
switch to `SELECT ... FOR UPDATE` for accounts flagged hot (a platform's own fee or cash
account), or shard the hot account into sub-accounts summed at read time.

**12. Limitation: the cached balance is maintained by Java, not the database.**

`balance_minor` is updated by the service under `@Version`. A writer that inserts postings
directly, which the database permits if they balance, would leave cached balances stale.
`DatabaseRulesIT.cachedBalancesEqualTheSumOfPostings` checks the invariant, but nothing
enforces it at write time. *With more time:* maintain balances with an `AFTER INSERT`
trigger on postings and keep `@Version` only for the overdraft check, or drop the cache and
read balances from a per-account summary table.

**13. Limitation: authentication is a shared HMAC secret.**

Tokens are HS256-signed with one secret from configuration, which suits a demo and tests.
Anyone who knows the secret can mint a token for any tenant. *With more time:* RS256 tokens
from an identity provider, verified against its JWKS endpoint, so the service holds no
signing key, plus scopes separating read from write.

**14. Limitation: multi-currency is stored, not converted.**

Entries balance per currency, and accounts are single-currency, which is correct. But
there's no FX: no conversion rates, no revaluation, and the GraphQL trial balance totals
assume one currency per tenant. *With more time:* an FX gain/loss account, rates per
effective date, and per-currency totals everywhere.

**15. Limitation: what isn't tested.**

Load beyond one machine; failover (the app has no read replicas and no Multi-AZ story);
period close is a simple flag, with no closing entries that zero revenue and expense into
retained earnings; and the GraphQL API has no query cost limits. *With more time:* closing
entries generated by the close, depth and complexity limits on GraphQL, and a k6 load test
recorded in BENCHMARK.md.

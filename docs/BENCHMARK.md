# Benchmarks and measured results

Measured numbers only, each with its command.

## Concurrency (I2)

```bash
LEDGERLINE_TEST_JDBC_URL=jdbc:postgresql://localhost:5432/ledgerline_test \
  ./gradlew test --rerun --tests '*ConcurrencyIT' -i | grep -E "concurrent spends|naive"
```

Apple M4 laptop, local Postgres 14.18, Hikari pool of 10, 100 client threads. Three
consecutive runs:

| Run | Posted | Refused | Optimistic-lock retries | Naive read-modify-write (expected 10,000) |
|---|---|---|---|---|
| 1 | 100 | 50 | 696 | 600 |
| 2 | 100 | 50 | 690 | 300 |
| 3 | 100 | 50 | 654 | 600 |

The correct result (100 posted, 50 refused, final balance 0) held every time. The naive
version lost 94% to 97% of updates. On a GitHub runner, one run had a spend exhaust its 12
attempts and surface as a 503 that the client retried; see INTERVIEW Q11.

## Image size

`./gradlew smokeTest` (needs Docker). In CI: **112.6 MB**: Alpine 3.21, a jlink-trimmed Java 21
runtime, and the layered application. The limit asserted by the test is 200 MB.

## Test suite

`./gradlew test`: 38 tests (unit and integration, with Testcontainers in CI), plus the smoke test.

## Not measured

Request throughput and latency under load (no load test yet), and behaviour on Postgres 16
under contention (only the functional suite runs on 16; the numbers above are from 14).

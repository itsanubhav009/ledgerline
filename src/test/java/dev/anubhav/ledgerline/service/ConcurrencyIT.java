package dev.anubhav.ledgerline.service;

import static dev.anubhav.ledgerline.Fixtures.account;
import static dev.anubhav.ledgerline.Fixtures.transfer;
import static org.assertj.core.api.Assertions.assertThat;

import dev.anubhav.ledgerline.IntegrationTest;
import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.domain.LedgerException;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** I2: concurrent postings against one account never lose an update or overspend. */
class ConcurrencyIT extends IntegrationTest {
    @Autowired
    AccountService accounts;

    @Autowired
    PostingService postings;

    @Autowired
    MeterRegistry meters;

    double retries() {
        return meters.find("ledger.posting.retries").counters().stream()
                .mapToDouble(c -> c.count())
                .sum();
    }

    /** Runs all tasks at the same instant from separate threads and waits for them. */
    static <T> List<Future<T>> race(int threads, List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> results = new ArrayList<>();
        for (Callable<T> task : tasks) {
            results.add(pool.submit(() -> {
                start.await();
                return task.call();
            }));
        }
        start.countDown();
        pool.shutdown();
        for (Future<T> f : results) {
            try {
                f.get();
            } catch (Exception ignored) {
                // inspected by the caller
            }
        }
        return results;
    }

    @Test
    void oneHundredFiftyConcurrentSpendsAgainstABalanceOfOneHundred() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID bank = account(accounts, tenant, "bank", AccountType.ASSET, true).id();
        UUID wallet = account(accounts, tenant, "wallet", AccountType.LIABILITY, false)
                .id();
        UUID revenue =
                account(accounts, tenant, "revenue", AccountType.REVENUE, true).id();
        postings.post(tenant, "top-up", transfer(wallet, bank, "100.00")); // the wallet holds 100.00

        double retriesBefore = retries();
        AtomicInteger ok = new AtomicInteger();
        AtomicInteger refused = new AtomicInteger();
        AtomicInteger gaveUp = new AtomicInteger();
        List<Callable<Void>> spends = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            String key = "spend-" + i;
            spends.add(() -> {
                // A client that honours "503 Retry-After": on a contention give-up it tries
                // again with the SAME idempotency key, so a retry can never post twice.
                for (; ; ) {
                    try {
                        postings.post(tenant, key, transfer(revenue, wallet, "1.00"));
                        ok.incrementAndGet();
                        return null;
                    } catch (LedgerException.InsufficientFunds e) {
                        refused.incrementAndGet();
                        return null;
                    } catch (PostingService.ContentionException e) {
                        gaveUp.incrementAndGet();
                    }
                }
            });
        }
        race(100, spends);

        long walletBalance = accounts.get(tenant, wallet).balanceMinor();
        long revenueBalance = accounts.get(tenant, revenue).balanceMinor();
        double retried = retries() - retriesBefore;
        System.out.printf(
                "150 concurrent spends of 1.00 from 100.00: %d posted, %d refused, %.0f retries, %d contention give-ups retried by the client%n",
                ok.get(), refused.get(), retried, gaveUp.get());
        assertThat(ok.get()).isEqualTo(100);
        assertThat(refused.get()).isEqualTo(50);
        assertThat(walletBalance).isZero(); // never negative, nothing lost
        assertThat(revenueBalance).isEqualTo(-10_000);
        assertThat(retried)
                .as("the test only proves something if transactions actually collided")
                .isPositive();
        Long postingsSum = adminJdbc()
                .queryForObject(
                        "SELECT coalesce(sum(amount_minor), 0) FROM postings WHERE account_id = ?", Long.class, wallet);
        assertThat(postingsSum).isEqualTo(walletBalance);
    }

    /**
     * Control experiment: the same race through a naive read-modify-write with no version
     * check. If this did NOT lose updates, the test above would prove nothing.
     */
    @Test
    void withoutOptimisticLockingTheSameRaceLosesUpdates() throws Exception {
        UUID tenant = UUID.randomUUID();
        UUID acct = account(accounts, tenant, "naive", AccountType.ASSET, true).id();
        JdbcTemplate jdbc = appJdbc();
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        List<Callable<Void>> increments = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            increments.add(() -> {
                tx.executeWithoutResult(s -> {
                    jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
                    Long current =
                            jdbc.queryForObject("SELECT balance_minor FROM accounts WHERE id = ?", Long.class, acct);
                    try {
                        Thread.sleep(2); // the window in which another transaction reads the same value
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    jdbc.update("UPDATE accounts SET balance_minor = ? WHERE id = ?", current + 100, acct);
                });
                return null;
            });
        }
        race(50, increments);
        Long finalBalance =
                adminJdbc().queryForObject("SELECT balance_minor FROM accounts WHERE id = ?", Long.class, acct);
        System.out.printf("naive read-modify-write: expected 10000, got %d%n", finalBalance);
        assertThat(finalBalance).as("lost updates").isLessThan(10_000);
    }
}

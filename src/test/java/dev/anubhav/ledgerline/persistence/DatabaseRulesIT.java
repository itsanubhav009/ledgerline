package dev.anubhav.ledgerline.persistence;

import static dev.anubhav.ledgerline.Fixtures.account;
import static dev.anubhav.ledgerline.Fixtures.transfer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import dev.anubhav.ledgerline.IntegrationTest;
import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.service.AccountService;
import dev.anubhav.ledgerline.service.PostingService;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Bypasses the Java service entirely and talks SQL as the application's database role, the
 * way a bug, a script, or a person with psql would. The database alone must keep the books sound.
 */
class DatabaseRulesIT extends IntegrationTest {
    @Autowired
    AccountService accounts;

    @Autowired
    PostingService postings;

    UUID tenant;
    UUID bank;
    UUID revenue;

    @BeforeEach
    void setUp() {
        tenant = UUID.randomUUID();
        bank = account(accounts, tenant, "bank", AccountType.ASSET, true).id();
        revenue = account(accounts, tenant, "sales", AccountType.REVENUE, true).id();
    }

    /** Runs SQL as ledgerline_app in one transaction with this test's tenant bound. */
    void asApp(Consumer<JdbcTemplate> work) {
        JdbcTemplate jdbc = appJdbc();
        new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource())).executeWithoutResult(s -> {
            jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
            work.accept(jdbc);
        });
    }

    /** Spring wraps database errors; the database's own message is on the innermost cause. */
    static String rootMessage(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        Throwable t = catchThrowable(call);
        assertThat(t).as("expected the database to refuse").isNotNull();
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }

    UUID insertEntry(JdbcTemplate jdbc, String key) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO journal_entries (id, tenant_id, idempotency_key, request_hash, description, effective_date)"
                        + " VALUES (?, ?, ?, 'h', 'raw sql', DATE '2026-12-06')",
                id,
                tenant,
                key);
        return id;
    }

    @Test
    void anUnbalancedEntryInsertedDirectlyIsRejectedAtCommit() {
        assertThat(rootMessage(() -> asApp(jdbc -> {
                    UUID e = insertEntry(jdbc, "raw-1");
                    jdbc.update(
                            "INSERT INTO postings (tenant_id, entry_id, account_id, amount_minor, currency)"
                                    + " VALUES (?, ?, ?, 10000, 'INR')",
                            tenant,
                            e,
                            bank);
                    jdbc.update(
                            "INSERT INTO postings (tenant_id, entry_id, account_id, amount_minor, currency)"
                                    + " VALUES (?, ?, ?, -9999, 'INR')",
                            tenant,
                            e,
                            revenue);
                })))
                .contains("does not balance");
    }

    @Test
    void anEntryWithFewerThanTwoPostingsIsRejected() {
        assertThat(rootMessage(() -> asApp(jdbc -> insertEntry(jdbc, "raw-2")))).contains("at least 2");
    }

    @Test
    void aBalancedEntryInsertedDirectlyIsAccepted() {
        asApp(jdbc -> {
            UUID e = insertEntry(jdbc, "raw-3");
            jdbc.update(
                    "INSERT INTO postings (tenant_id, entry_id, account_id, amount_minor, currency)"
                            + " VALUES (?, ?, ?, 500, 'INR'), (?, ?, ?, -500, 'INR')",
                    tenant,
                    e,
                    bank,
                    tenant,
                    e,
                    revenue);
        });
    }

    @Test
    void historyCannotBeEditedOrDeletedEvenByTheSchemaOwner() {
        UUID entry =
                postings.post(tenant, "real", transfer(revenue, bank, "10.00")).entryId();
        assertThat(rootMessage(() ->
                        asApp(jdbc -> jdbc.update("UPDATE postings SET amount_minor = 1 WHERE entry_id = ?", entry))))
                .contains("permission denied");
        assertThat(rootMessage(() -> asApp(jdbc -> jdbc.update("DELETE FROM journal_entries WHERE id = ?", entry))))
                .contains("permission denied");
        // The owner has the privilege, so this reaches the trigger, which refuses.
        assertThat(rootMessage(
                        () -> adminJdbc().update("UPDATE postings SET amount_minor = 1 WHERE entry_id = ?", entry)))
                .contains("append-only");
        assertThat(rootMessage(() -> adminJdbc().update("DELETE FROM journal_entries WHERE id = ?", entry)))
                .contains("append-only");
    }

    @Test
    void aPostingInADifferentCurrencyFromItsAccountIsRejected() {
        assertThat(rootMessage(() -> asApp(jdbc -> {
                    UUID e = insertEntry(jdbc, "raw-4");
                    jdbc.update(
                            "INSERT INTO postings (tenant_id, entry_id, account_id, amount_minor, currency)"
                                    + " VALUES (?, ?, ?, 500, 'USD'), (?, ?, ?, -500, 'USD')",
                            tenant,
                            e,
                            bank,
                            tenant,
                            e,
                            revenue);
                })))
                .contains("foreign key");
    }

    @Test
    void entriesCannotBePostedIntoAClosedPeriod() {
        asApp(jdbc -> jdbc.update("INSERT INTO closed_periods (tenant_id, period) VALUES (?, '2026-12')", tenant));
        assertThat(rootMessage(() -> postings.post(tenant, "late", transfer(revenue, bank, "1.00"))))
                .contains("period 2026-12 is closed");
    }

    @Test
    void cachedBalancesEqualTheSumOfPostings() {
        for (int i = 0; i < 20; i++) {
            postings.post(tenant, "r-" + i, transfer(revenue, bank, (i + 1) + ".25"));
        }
        var mismatches = adminJdbc()
                .queryForList(
                        "SELECT a.code FROM accounts a LEFT JOIN postings p ON p.account_id = a.id"
                                + " WHERE a.tenant_id = ? GROUP BY a.id, a.code, a.balance_minor"
                                + " HAVING a.balance_minor <> coalesce(sum(p.amount_minor), 0)",
                        String.class,
                        tenant);
        assertThat(mismatches).isEmpty();
    }
}

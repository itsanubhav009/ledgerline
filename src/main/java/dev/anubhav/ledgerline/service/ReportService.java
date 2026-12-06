package dev.anubhav.ledgerline.service;

import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.domain.LedgerException;
import dev.anubhav.ledgerline.persistence.AccountEntity;
import dev.anubhav.ledgerline.persistence.AccountRepository;
import dev.anubhav.ledgerline.persistence.TenantSession;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reports are computed in SQL, not Java. A running balance needs every posting in order; a
 * window function computes it in one pass inside the database, from one consistent snapshot,
 * and sends back only the rows of the requested range instead of the account's whole history.
 */
@Service
public class ReportService {
    private final JdbcClient jdbc;
    private final TenantSession tenant;
    private final AccountRepository accounts;

    public ReportService(JdbcClient jdbc, TenantSession tenant, AccountRepository accounts) {
        this.jdbc = jdbc;
        this.tenant = tenant;
        this.accounts = accounts;
    }

    public record StatementLine(
            UUID entryId, LocalDate effectiveDate, String description, long amountMinor, long runningMinor) {}

    public record Statement(
            AccountEntity account,
            LocalDate from,
            LocalDate to,
            long openingMinor,
            long closingMinor,
            List<StatementLine> lines) {}

    public record TrialBalanceRow(
            UUID accountId, String code, String name, AccountType type, String currency, long rawMinor) {
        public long debitMinor() {
            return Math.max(rawMinor, 0);
        }

        public long creditMinor() {
            return Math.max(-rawMinor, 0);
        }
    }

    public record TrialBalance(LocalDate asOf, List<TrialBalanceRow> rows) {}

    /**
     * Amounts are raw (debits positive). The opening balance is everything before {@code from};
     * the running balance starts from it. REPEATABLE READ makes the opening-balance subquery and
     * the window see the same snapshot, so a posting committed mid-query cannot split them.
     */
    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public Statement statement(UUID tenantId, UUID accountId, LocalDate from, LocalDate to) {
        tenant.bind(tenantId);
        AccountEntity account =
                accounts.findById(accountId).orElseThrow(() -> new LedgerException.NotFound("account " + accountId));
        long opening = jdbc.sql(
                        """
                        SELECT coalesce(sum(p.amount_minor), 0)
                          FROM postings p JOIN journal_entries e ON e.id = p.entry_id
                         WHERE p.account_id = :account AND e.effective_date < :from""")
                .param("account", accountId)
                .param("from", from)
                .query(Long.class)
                .single();
        List<StatementLine> lines = jdbc.sql(
                        """
                        SELECT e.id, e.effective_date, e.description, p.amount_minor,
                               :opening + sum(p.amount_minor) OVER (ORDER BY e.effective_date, e.posted_at, p.id) AS running
                          FROM postings p JOIN journal_entries e ON e.id = p.entry_id
                         WHERE p.account_id = :account AND e.effective_date BETWEEN :from AND :to
                         ORDER BY e.effective_date, e.posted_at, p.id""")
                .param("opening", opening)
                .param("account", accountId)
                .param("from", from)
                .param("to", to)
                .query((rs, i) -> new StatementLine(
                        rs.getObject(1, UUID.class),
                        rs.getObject(2, LocalDate.class),
                        rs.getString(3),
                        rs.getLong(4),
                        rs.getLong(5)))
                .list();
        long closing = lines.isEmpty() ? opening : lines.getLast().runningMinor();
        return new Statement(account, from, to, opening, closing, lines);
    }

    @Transactional(readOnly = true, isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    public TrialBalance trialBalance(UUID tenantId, LocalDate asOf) {
        tenant.bind(tenantId);
        return new TrialBalance(asOf, trialBalanceRows(asOf));
    }

    private List<TrialBalanceRow> trialBalanceRows(LocalDate asOf) {
        return jdbc.sql(
                        """
                        SELECT a.id, a.code, a.name, a.type, a.currency,
                               coalesce(sum(p.amount_minor) FILTER (WHERE e.effective_date <= :asOf), 0) AS raw
                          FROM accounts a
                          LEFT JOIN postings p ON p.account_id = a.id
                          LEFT JOIN journal_entries e ON e.id = p.entry_id
                         GROUP BY a.id, a.code, a.name, a.type, a.currency
                         ORDER BY a.code""")
                .param("asOf", asOf)
                .query((rs, i) -> new TrialBalanceRow(
                        rs.getObject(1, UUID.class),
                        rs.getString(2),
                        rs.getString(3),
                        AccountType.valueOf(rs.getString(4)),
                        rs.getString(5),
                        rs.getLong(6)))
                .list();
    }

    /**
     * Closes a finished month: no entry dated inside it can be posted afterwards (the database
     * trigger enforces it). Returns the trial balance at the period's last day. Idempotent.
     */
    @Transactional
    public TrialBalance closePeriod(UUID tenantId, YearMonth period, LocalDate today) {
        tenant.bind(tenantId);
        if (!period.atEndOfMonth().isBefore(today)) {
            throw new IllegalArgumentException("period " + period + " has not ended yet");
        }
        jdbc.sql("INSERT INTO closed_periods (tenant_id, period) VALUES (:t, :p) ON CONFLICT DO NOTHING")
                .param("t", tenantId)
                .param("p", period.toString())
                .update();
        return new TrialBalance(period.atEndOfMonth(), trialBalanceRows(period.atEndOfMonth()));
    }
}

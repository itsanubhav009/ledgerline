package dev.anubhav.ledgerline.graphql;

import dev.anubhav.ledgerline.persistence.AccountEntity;
import dev.anubhav.ledgerline.security.CurrentTenant;
import dev.anubhav.ledgerline.service.AccountService;
import dev.anubhav.ledgerline.service.ReportService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Controller;

/** Each {@code @QueryMapping} method resolves the Query field of the same name in schema.graphqls. */
@Controller
public class ReportingGraphQl {
    private final AccountService accounts;
    private final ReportService reports;

    public ReportingGraphQl(AccountService accounts, ReportService reports) {
        this.accounts = accounts;
        this.reports = reports;
    }

    @QueryMapping
    public Map<String, Object> account(@AuthenticationPrincipal Jwt jwt, @Argument UUID id) {
        return account(accounts.get(CurrentTenant.of(jwt), id));
    }

    @QueryMapping
    public Map<String, Object> statement(
            @AuthenticationPrincipal Jwt jwt, @Argument UUID accountId, @Argument String from, @Argument String to) {
        var s = reports.statement(CurrentTenant.of(jwt), accountId, LocalDate.parse(from), LocalDate.parse(to));
        String ccy = s.account().currency();
        return Map.of(
                "account", account(s.account()),
                "from", from,
                "to", to,
                "opening", dec(s.openingMinor(), ccy),
                "closing", dec(s.closingMinor(), ccy),
                "lines",
                        s.lines().stream()
                                .map(l -> Map.of(
                                        "entryId", l.entryId(),
                                        "effectiveDate", l.effectiveDate().toString(),
                                        "description", l.description(),
                                        "amount", dec(l.amountMinor(), ccy),
                                        "running", dec(l.runningMinor(), ccy)))
                                .toList());
    }

    @QueryMapping
    public Map<String, Object> trialBalance(@AuthenticationPrincipal Jwt jwt, @Argument String asOf) {
        var tb = reports.trialBalance(CurrentTenant.of(jwt), LocalDate.parse(asOf));
        List<ReportService.TrialBalanceRow> rows = tb.rows();
        // Totals are per currency in reality; the GraphQL view assumes one currency per tenant.
        String ccy = rows.isEmpty() ? "INR" : rows.getFirst().currency();
        return Map.of(
                "asOf", asOf,
                "rows",
                        rows.stream()
                                .map(r -> Map.of(
                                        "code",
                                        r.code(),
                                        "name",
                                        r.name(),
                                        "type",
                                        r.type().name(),
                                        "currency",
                                        r.currency(),
                                        "debit",
                                        dec(r.debitMinor(), r.currency()),
                                        "credit",
                                        dec(r.creditMinor(), r.currency())))
                                .toList(),
                "totalDebits",
                        dec(
                                rows.stream()
                                        .mapToLong(ReportService.TrialBalanceRow::debitMinor)
                                        .sum(),
                                ccy),
                "totalCredits",
                        dec(
                                rows.stream()
                                        .mapToLong(ReportService.TrialBalanceRow::creditMinor)
                                        .sum(),
                                ccy));
    }

    private static Map<String, Object> account(AccountEntity a) {
        return Map.of(
                "id",
                a.id(),
                "code",
                a.code(),
                "name",
                a.name(),
                "type",
                a.type().name(),
                "currency",
                a.currency(),
                "balance",
                dec(a.balanceMinor(), a.currency()),
                "naturalBalance",
                dec(a.type().naturalBalance(a.balanceMinor()), a.currency()));
    }

    private static String dec(long minor, String currency) {
        return BigDecimal.valueOf(minor, Currency.getInstance(currency).getDefaultFractionDigits())
                .toPlainString();
    }
}

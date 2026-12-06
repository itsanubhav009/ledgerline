package dev.anubhav.ledgerline.api;

import dev.anubhav.ledgerline.security.CurrentTenant;
import dev.anubhav.ledgerline.service.ReportService;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReportController {
    private final ReportService reports;
    private final Clock clock;

    public ReportController(ReportService reports, Clock clock) {
        this.reports = reports;
        this.clock = clock;
    }

    @GetMapping("/accounts/{id}/statement")
    public ReportService.Statement statement(
            @AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID id,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("from must not be after to");
        }
        return reports.statement(CurrentTenant.of(jwt), id, from, to);
    }

    @GetMapping("/reports/trial-balance")
    public ReportService.TrialBalance trialBalance(
            @AuthenticationPrincipal Jwt jwt,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate asOf) {
        return reports.trialBalance(CurrentTenant.of(jwt), asOf);
    }

    @PostMapping("/periods/{period}/close")
    public ReportService.TrialBalance close(@AuthenticationPrincipal Jwt jwt, @PathVariable YearMonth period) {
        return reports.closePeriod(CurrentTenant.of(jwt), period, LocalDate.now(clock));
    }
}

package dev.anubhav.ledgerline.api;

import dev.anubhav.ledgerline.api.Dtos.AccountView;
import dev.anubhav.ledgerline.api.Dtos.CreateAccount;
import dev.anubhav.ledgerline.security.CurrentTenant;
import dev.anubhav.ledgerline.service.AccountService;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/accounts")
public class AccountController {
    private final AccountService accounts;

    public AccountController(AccountService accounts) {
        this.accounts = accounts;
    }

    /** {@code @AuthenticationPrincipal Jwt}: Spring Security injects the verified token. */
    @PostMapping
    public ResponseEntity<AccountView> create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateAccount req) {
        var a = accounts.create(
                CurrentTenant.of(jwt), req.code(), req.name(), req.type(), req.currency(), req.allowNegative());
        return ResponseEntity.created(URI.create("/accounts/" + a.id())).body(AccountView.of(a));
    }

    @GetMapping("/{id}")
    public AccountView get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        return AccountView.of(accounts.get(CurrentTenant.of(jwt), id));
    }
}

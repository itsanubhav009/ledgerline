package dev.anubhav.ledgerline.service;

import dev.anubhav.ledgerline.domain.AccountType;
import dev.anubhav.ledgerline.domain.LedgerException;
import dev.anubhav.ledgerline.persistence.AccountEntity;
import dev.anubhav.ledgerline.persistence.AccountRepository;
import dev.anubhav.ledgerline.persistence.TenantSession;
import java.util.Currency;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService {
    private final AccountRepository accounts;
    private final TenantSession tenant;

    public AccountService(AccountRepository accounts, TenantSession tenant) {
        this.accounts = accounts;
        this.tenant = tenant;
    }

    /**
     * {@code @Transactional}: Spring wraps this bean in a proxy that opens a transaction before
     * the method and commits after it (rolls back on a RuntimeException). Only calls that come
     * through the proxy are transactional, so a method calling another method on {@code this}
     * does not start a new transaction.
     */
    @Transactional
    public AccountEntity create(
            UUID tenantId, String code, String name, AccountType type, String currency, boolean allowNegative) {
        tenant.bind(tenantId);
        tenant.ensureTenantExists(tenantId);
        Currency.getInstance(currency); // rejects unknown ISO codes
        return accounts.save(new AccountEntity(UUID.randomUUID(), tenantId, code, name, type, currency, allowNegative));
    }

    @Transactional(readOnly = true)
    public AccountEntity get(UUID tenantId, UUID accountId) {
        tenant.bind(tenantId);
        return accounts.findById(accountId).orElseThrow(() -> new LedgerException.NotFound("account " + accountId));
    }
}

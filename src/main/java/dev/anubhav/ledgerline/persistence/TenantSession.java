package dev.anubhav.ledgerline.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Tells Postgres which tenant the current transaction acts for. {@code set_config(..., true)}
 * is transaction-local: it disappears at COMMIT or ROLLBACK, so a pooled connection can never
 * carry one request's tenant into the next request.
 */
@Component
public class TenantSession {

    @PersistenceContext
    private EntityManager em;

    public void bind(UUID tenantId) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("tenant must be bound inside a transaction");
        }
        em.createNativeQuery("SELECT set_config('app.tenant_id', :tenant, true)")
                .setParameter("tenant", tenantId.toString())
                .getSingleResult();
    }

    /**
     * Creates the tenant's row on first use. Accounts are the first thing any tenant creates,
     * so only account creation calls this. RLS's WITH CHECK allows only the bound tenant's row.
     */
    public void ensureTenantExists(UUID tenantId) {
        em.createNativeQuery("INSERT INTO tenants (id, name) VALUES (:id, :name) ON CONFLICT (id) DO NOTHING")
                .setParameter("id", tenantId)
                .setParameter("name", "tenant-" + tenantId)
                .executeUpdate();
    }
}

package dev.anubhav.ledgerline.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jwt.JWTClaimsSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** I4: tries to read and write another tenant's data, through the API and around it. */
class TenantIsolationIT extends ApiTest {
    UUID tenantA = UUID.randomUUID();
    UUID tenantB = UUID.randomUUID();
    String accountA;
    String accountB;

    String create(UUID tenant, String code) throws Exception {
        var res = mvc.perform(post("/accounts")
                        .header("Authorization", bearer(tenant))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"code\":\"" + code
                                + "\",\"name\":\"x\",\"type\":\"ASSET\",\"currency\":\"INR\",\"allowNegative\":true}"))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(res.getResponse().getContentAsString(), "$.id");
    }

    @BeforeEach
    void setUp() throws Exception {
        accountA = create(tenantA, "a-cash");
        accountB = create(tenantB, "b-cash");
    }

    @Test
    void theApiShowsAnotherTenantsAccountAsNotFound() throws Exception {
        mvc.perform(get("/accounts/" + accountA).header("Authorization", bearer(tenantB)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/accounts/" + accountA + "/statement")
                        .param("from", "2026-01-01")
                        .param("to", "2026-12-31")
                        .header("Authorization", bearer(tenantB)))
                .andExpect(status().isNotFound());
    }

    @Test
    void tenantBCannotPostAgainstTenantAsAccount() throws Exception {
        String body =
                """
                {"description":"steal","effectiveDate":"2026-11-03","lines":[
                  {"accountId":"%s","side":"DEBIT","amount":"1.00","currency":"INR"},
                  {"accountId":"%s","side":"CREDIT","amount":"1.00","currency":"INR"}]}"""
                        .formatted(accountB, accountA);
        mvc.perform(post("/entries")
                        .header("Authorization", bearer(tenantB))
                        .header("Idempotency-Key", "x")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isNotFound());
        Long postings = adminJdbc()
                .queryForObject("SELECT count(*) FROM postings WHERE account_id = ?::uuid", Long.class, accountA);
        assertThat(postings).isZero();
    }

    @Test
    void requestsWithoutAValidTenantClaimAreRefused() throws Exception {
        mvc.perform(get("/accounts/" + accountA)).andExpect(status().isUnauthorized());
        String noTenant = "Bearer " + sign(new JWTClaimsSet.Builder());
        mvc.perform(get("/accounts/" + accountA).header("Authorization", noTenant))
                .andExpect(status().isForbidden());
        String forged = bearer(tenantA).substring(0, bearer(tenantA).length() - 3) + "abc";
        mvc.perform(get("/accounts/" + accountA).header("Authorization", forged))
                .andExpect(status().isUnauthorized());
    }

    /** Around the API: raw SQL as the application role, bound to tenant B. */
    @Test
    void theDatabaseItselfRefusesCrossTenantAccess() {
        JdbcTemplate jdbc = appJdbc();
        var tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        tx.executeWithoutResult(s -> {
            jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantB.toString());
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts WHERE id = ?::uuid", Long.class, accountA))
                    .as("A's account is invisible to B")
                    .isZero();
            assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts", Long.class))
                    .isEqualTo(1);
        });
        Throwable writeAsA = catchThrowable(() -> tx.executeWithoutResult(s -> {
            jdbc.queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, tenantB.toString());
            jdbc.update(
                    "INSERT INTO accounts (id, tenant_id, code, name, type, currency) VALUES (?, ?, 'evil', 'x', 'ASSET', 'INR')",
                    UUID.randomUUID(),
                    tenantA);
        }));
        assertThat(rootMessage(writeAsA)).contains("row-level security");
        // Forgetting to bind a tenant fails closed: no rows at all.
        tx.executeWithoutResult(s -> assertThat(jdbc.queryForObject("SELECT count(*) FROM accounts", Long.class))
                .isZero());
    }

    static String rootMessage(Throwable t) {
        assertThat(t).isNotNull();
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getMessage();
    }
}

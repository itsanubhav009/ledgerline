package dev.anubhav.ledgerline.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

class LedgerApiIT extends ApiTest {
    UUID tenant;
    String auth;
    String bank;
    String sales;

    String createAccount(String code, String type) throws Exception {
        var res = mvc.perform(post("/accounts")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                """
                                {"code":"%s","name":"%s","type":"%s","currency":"INR","allowNegative":true}"""
                                        .formatted(code, code, type)))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(res.getResponse().getContentAsString(), "$.id");
    }

    String entry(String amount, String date) {
        return """
                {"description":"sale","effectiveDate":"%s","lines":[
                  {"accountId":"%s","side":"DEBIT","amount":"%s","currency":"INR"},
                  {"accountId":"%s","side":"CREDIT","amount":"%s","currency":"INR"}]}"""
                .formatted(date, bank, amount, sales, amount);
    }

    @BeforeEach
    void setUp() throws Exception {
        tenant = UUID.randomUUID();
        auth = bearer(tenant);
        bank = createAccount("1000-bank", "ASSET");
        sales = createAccount("4000-sales", "REVENUE");
    }

    @Test
    void postReplayAndConflictFollowIdempotencySemantics() throws Exception {
        var first = mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .header("Idempotency-Key", "abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(entry("250.50", "2026-11-03")))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.postings.length()").value(2))
                .andReturn();
        String id = JsonPath.read(first.getResponse().getContentAsString(), "$.id");

        mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .header("Idempotency-Key", "abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(entry("250.50", "2026-11-03")))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(id));

        mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .header("Idempotency-Key", "abc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(entry("999.00", "2026-11-03")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("IdempotencyConflict"));

        mvc.perform(get("/accounts/" + bank).header("Authorization", auth))
                .andExpect(jsonPath("$.balance").value("250.50"));
    }

    @Test
    void errorsAreProblemDocuments() throws Exception {
        mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(entry("1.00", "2026-11-03")))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", "application/problem+json"));
        mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .header("Idempotency-Key", "v")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"description\":\"\",\"effectiveDate\":\"2026-11-03\",\"lines\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(header().string("Content-Type", "application/problem+json"));
        mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .header("Idempotency-Key", "u")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(
                                entry("1.00", "2026-11-03").replaceFirst("\"amount\":\"1.00\"", "\"amount\":\"2.00\"")))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.title").value("UnbalancedEntryException"));
        mvc.perform(get("/accounts/" + UUID.randomUUID()).header("Authorization", auth))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void statementRunningBalanceTrialBalanceAndPeriodClose() throws Exception {
        for (String[] e : new String[][] {{"100.00", "2026-10-15"}, {"40.00", "2026-11-02"}, {"60.00", "2026-11-20"}}) {
            mvc.perform(post("/entries")
                            .header("Authorization", auth)
                            .header("Idempotency-Key", "e-" + e[1])
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(entry(e[0], e[1])))
                    .andExpect(status().isCreated());
        }
        mvc.perform(get("/accounts/" + bank + "/statement")
                        .param("from", "2026-11-01")
                        .param("to", "2026-11-30")
                        .header("Authorization", auth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.openingMinor").value(10000))
                .andExpect(jsonPath("$.lines[0].runningMinor").value(14000))
                .andExpect(jsonPath("$.lines[1].runningMinor").value(20000))
                .andExpect(jsonPath("$.closingMinor").value(20000));

        var tb = mvc.perform(get("/reports/trial-balance")
                        .param("asOf", "2026-11-30")
                        .header("Authorization", auth))
                .andExpect(status().isOk())
                .andReturn()
                .getResponse()
                .getContentAsString();
        java.util.List<Integer> raws = JsonPath.read(tb, "$.rows[*].rawMinor");
        org.assertj.core.api.Assertions.assertThat(
                        raws.stream().mapToInt(Integer::intValue).sum())
                .as("debits equal credits")
                .isZero();

        mvc.perform(post("/periods/2026-10/close").header("Authorization", auth))
                .andExpect(status().isOk());
        mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .header("Idempotency-Key", "backdated")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(entry("5.00", "2026-10-31")))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.title").value("PeriodClosed"));
    }

    @Test
    void graphqlServesTheSameStatement() throws Exception {
        mvc.perform(post("/entries")
                        .header("Authorization", auth)
                        .header("Idempotency-Key", "g")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(entry("12.34", "2026-11-05")))
                .andExpect(status().isCreated());
        String query =
                """
                {"query":"{ statement(accountId: \\"%s\\", from: \\"2026-11-01\\", to: \\"2026-11-30\\") { closing lines { amount running } } }"}"""
                        .formatted(bank);
        mvc.perform(post("/graphql")
                        .header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(query))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.statement.closing").value("12.34"))
                .andExpect(jsonPath("$.data.statement.lines[0].running").value("12.34"));
    }
}

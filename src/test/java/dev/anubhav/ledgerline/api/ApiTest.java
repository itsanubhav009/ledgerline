package dev.anubhav.ledgerline.api;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import dev.anubhav.ledgerline.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

/** HTTP tests sign real HS256 tokens, so they go through the same JWT decoder as production. */
@AutoConfigureMockMvc
public abstract class ApiTest extends IntegrationTest {
    static final String SECRET = "dev-only-secret-change-me-dev-only-secret-change-me";

    @Autowired
    protected MockMvc mvc;

    protected static String bearer(UUID tenant) {
        return "Bearer " + sign(new JWTClaimsSet.Builder().claim("tenant_id", tenant.toString()));
    }

    protected static String sign(JWTClaimsSet.Builder claims) {
        try {
            var jwt = new SignedJWT(
                    new JWSHeader(JWSAlgorithm.HS256),
                    claims.subject("test-user")
                            .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                            .build());
            jwt.sign(new MACSigner(SECRET.getBytes(StandardCharsets.UTF_8)));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}

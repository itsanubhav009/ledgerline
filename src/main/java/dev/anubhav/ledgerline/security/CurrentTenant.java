package dev.anubhav.ledgerline.security;

import java.util.UUID;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

/** Reads the tenant from a verified token. A token without a valid tenant claim is refused. */
public final class CurrentTenant {
    private CurrentTenant() {}

    public static UUID of(Jwt jwt) {
        String claim = jwt.getClaimAsString("tenant_id");
        if (claim == null) {
            throw new AccessDeniedException("token has no tenant_id claim");
        }
        try {
            return UUID.fromString(claim);
        } catch (IllegalArgumentException e) {
            throw new AccessDeniedException("tenant_id claim is not a UUID");
        }
    }
}

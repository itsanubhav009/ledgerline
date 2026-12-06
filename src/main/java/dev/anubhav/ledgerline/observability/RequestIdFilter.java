package dev.anubhav.ledgerline.observability;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Puts request_id and tenant_id into the logging MDC (mapped diagnostic context), so every log
 * line written while handling a request carries both, and echoes the request id to the client.
 * Ordered after Spring Security so the tenant is known.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
public class RequestIdFilter extends OncePerRequestFilter {
    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String incoming = req.getHeader("X-Request-Id");
        String requestId = incoming != null && incoming.matches("[A-Za-z0-9-]{1,64}")
                ? incoming
                : UUID.randomUUID().toString();
        MDC.put("request_id", requestId);
        if (SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken t) {
            Object tenant = t.getToken().getClaims().get("tenant_id");
            if (tenant != null) {
                MDC.put("tenant_id", tenant.toString());
            }
        }
        res.setHeader("X-Request-Id", requestId);
        try {
            chain.doFilter(req, res);
        } finally {
            MDC.remove("request_id");
            MDC.remove("tenant_id");
        }
    }
}

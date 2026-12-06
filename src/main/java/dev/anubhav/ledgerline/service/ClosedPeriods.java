package dev.anubhav.ledgerline.service;

import java.time.YearMonth;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads closed periods inside the caller's transaction, so RLS scopes it to the bound tenant. */
@Component
public class ClosedPeriods {
    private final JdbcClient jdbc;

    public ClosedPeriods(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean isClosed(YearMonth period) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM closed_periods WHERE period = :p)")
                .param("p", period.toString())
                .query(Boolean.class)
                .single();
    }
}

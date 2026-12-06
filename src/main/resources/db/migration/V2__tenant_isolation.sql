-- I4: tenant isolation in the database. The application connects as ledgerline_app,
-- which is neither a superuser nor BYPASSRLS, so these policies always apply to it.
-- Each transaction sets app.tenant_id first (TenantSession). If it forgets, the setting
-- is NULL, the policies match no rows, and the request sees nothing: it fails closed.

DO $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'ledgerline_app') THEN
    CREATE ROLE ledgerline_app LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD '${appPassword}';
  ELSE
    ALTER ROLE ledgerline_app WITH LOGIN NOSUPERUSER NOBYPASSRLS PASSWORD '${appPassword}';
  END IF;
END
$$;

GRANT USAGE ON SCHEMA public TO ledgerline_app;
GRANT SELECT, INSERT ON tenants, journal_entries, postings, closed_periods TO ledgerline_app;
GRANT SELECT, INSERT, UPDATE ON accounts TO ledgerline_app;
-- No DELETE and no UPDATE on the journal, even before the triggers are reached.

CREATE FUNCTION current_tenant() RETURNS uuid LANGUAGE sql STABLE AS
  $$ SELECT nullif(current_setting('app.tenant_id', true), '')::uuid $$;

DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['accounts', 'journal_entries', 'postings', 'closed_periods'] LOOP
    EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
    EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
    EXECUTE format('CREATE POLICY tenant_isolation ON %I USING (tenant_id = current_tenant()) WITH CHECK (tenant_id = current_tenant())', t);
  END LOOP;
END
$$;

-- Tenants are created by an operator path, but a tenant may read its own row.
ALTER TABLE tenants ENABLE ROW LEVEL SECURITY;
ALTER TABLE tenants FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_self ON tenants USING (id = current_tenant()) WITH CHECK (id = current_tenant());

-- Ledgerline schema. Every rule that protects money lives here, not only in Java:
-- a bug in the service, or a person with psql, still cannot unbalance the books.

CREATE TABLE tenants (
  id          uuid PRIMARY KEY,
  name        text NOT NULL UNIQUE,
  created_at  timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE accounts (
  id              uuid        PRIMARY KEY,
  tenant_id       uuid        NOT NULL REFERENCES tenants (id),
  code            text        NOT NULL,
  name            text        NOT NULL,
  type            text        NOT NULL CHECK (type IN ('ASSET', 'LIABILITY', 'EQUITY', 'REVENUE', 'EXPENSE')),
  currency        varchar(3)  NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
  allow_negative  boolean     NOT NULL DEFAULT false,
  -- Sum of this account's postings, debits positive. Maintained by the service under
  -- optimistic locking (version); test/ReconciliationIT checks it against the postings.
  balance_minor   bigint      NOT NULL DEFAULT 0,
  version         bigint      NOT NULL DEFAULT 0,
  created_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (tenant_id, code),
  -- Targets for the composite foreign keys below.
  UNIQUE (tenant_id, id),
  UNIQUE (tenant_id, id, currency)
);

CREATE TABLE journal_entries (
  id                 uuid        PRIMARY KEY,
  tenant_id          uuid        NOT NULL REFERENCES tenants (id),
  idempotency_key    text        NOT NULL CHECK (length(idempotency_key) BETWEEN 1 AND 255),
  request_hash       text        NOT NULL,
  description        text        NOT NULL,
  effective_date     date        NOT NULL,
  posted_at          timestamptz NOT NULL DEFAULT now(),
  -- A correction is a new entry pointing at the one it reverses; UNIQUE means once only.
  reverses_entry_id  uuid        UNIQUE,
  UNIQUE (tenant_id, id),
  UNIQUE (tenant_id, idempotency_key),
  FOREIGN KEY (tenant_id, reverses_entry_id) REFERENCES journal_entries (tenant_id, id)
);

CREATE TABLE postings (
  id            bigint  GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  tenant_id     uuid    NOT NULL,
  entry_id      uuid    NOT NULL,
  account_id    uuid    NOT NULL,
  -- Minor units (paise, cents). Debit positive, credit negative. Never zero.
  amount_minor  bigint  NOT NULL CHECK (amount_minor <> 0),
  currency      varchar(3) NOT NULL,
  -- Composite keys: a posting can only touch an entry and an account of its own tenant,
  -- and only in the account's own currency.
  FOREIGN KEY (tenant_id, entry_id) REFERENCES journal_entries (tenant_id, id),
  FOREIGN KEY (tenant_id, account_id, currency) REFERENCES accounts (tenant_id, id, currency)
);
CREATE INDEX postings_account_idx ON postings (account_id, entry_id);
CREATE INDEX postings_entry_idx ON postings (entry_id);

CREATE TABLE closed_periods (
  tenant_id  uuid        NOT NULL REFERENCES tenants (id),
  period     char(7)     NOT NULL CHECK (period ~ '^[0-9]{4}-(0[1-9]|1[0-2])$'),
  closed_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (tenant_id, period)
);

-- I1: every entry balances. Deferred to commit, so the postings of one entry can be
-- inserted one by one and are checked together, once, when the transaction ends.
CREATE FUNCTION check_entry_balanced() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  entry uuid;
  n int;
  bad text;
BEGIN
  -- One function serves both triggers. NEW is a different row type on each table, so each
  -- field is read only in the branch for the table that has it (a CASE would read both).
  IF TG_TABLE_NAME = 'postings' THEN
    entry := NEW.entry_id;
  ELSE
    entry := NEW.id;
  END IF;
  SELECT count(*) INTO n FROM postings WHERE entry_id = entry;
  IF n < 2 THEN
    RAISE EXCEPTION 'journal entry % has % posting(s); at least 2 are required', entry, n
      USING ERRCODE = 'check_violation';
  END IF;
  SELECT string_agg(currency || ' off by ' || total, ', ') INTO bad
    FROM (SELECT currency, sum(amount_minor) AS total FROM postings WHERE entry_id = entry GROUP BY currency) s
   WHERE total <> 0;
  IF bad IS NOT NULL THEN
    RAISE EXCEPTION 'journal entry % does not balance: %', entry, bad USING ERRCODE = 'check_violation';
  END IF;
  RETURN NULL;
END;
$$;

CREATE CONSTRAINT TRIGGER entry_balanced_on_posting
  AFTER INSERT ON postings DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION check_entry_balanced();
CREATE CONSTRAINT TRIGGER entry_balanced_on_entry
  AFTER INSERT ON journal_entries DEFERRABLE INITIALLY DEFERRED
  FOR EACH ROW EXECUTE FUNCTION check_entry_balanced();

-- I3: the journal is immutable. Corrections are reversing entries.
CREATE FUNCTION reject_journal_mutation() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION '% is append-only: % rejected', TG_TABLE_NAME, TG_OP USING ERRCODE = 'insufficient_privilege';
END;
$$;
CREATE TRIGGER journal_entries_immutable BEFORE UPDATE OR DELETE ON journal_entries
  FOR EACH ROW EXECUTE FUNCTION reject_journal_mutation();
CREATE TRIGGER postings_immutable BEFORE UPDATE OR DELETE ON postings
  FOR EACH ROW EXECUTE FUNCTION reject_journal_mutation();

-- An account's identity never changes; only its cached balance and version move.
CREATE FUNCTION protect_account_identity() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.tenant_id <> OLD.tenant_id OR NEW.currency <> OLD.currency OR NEW.type <> OLD.type OR NEW.id <> OLD.id THEN
    RAISE EXCEPTION 'account % identity is immutable', OLD.id USING ERRCODE = 'insufficient_privilege';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER accounts_identity BEFORE UPDATE ON accounts FOR EACH ROW EXECUTE FUNCTION protect_account_identity();
CREATE TRIGGER accounts_no_delete BEFORE DELETE ON accounts FOR EACH ROW EXECUTE FUNCTION reject_journal_mutation();

-- Closed periods accept no new entries.
CREATE FUNCTION reject_closed_period() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM closed_periods
              WHERE tenant_id = NEW.tenant_id AND period = to_char(NEW.effective_date, 'YYYY-MM')) THEN
    RAISE EXCEPTION 'period % is closed', to_char(NEW.effective_date, 'YYYY-MM') USING ERRCODE = 'check_violation';
  END IF;
  RETURN NEW;
END;
$$;
CREATE TRIGGER journal_entries_open_period BEFORE INSERT ON journal_entries
  FOR EACH ROW EXECUTE FUNCTION reject_closed_period();

-- PostgreSQL only: the database enforces the bookkeeping rules even if application code is wrong.

-- 1. The ledger is append-only, like the audit log.
CREATE OR REPLACE FUNCTION prevent_ledger_change() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'ledger_entries is append-only';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER ledger_entries_append_only
    BEFORE UPDATE OR DELETE ON ledger_entries
    FOR EACH ROW EXECUTE FUNCTION prevent_ledger_change();

-- 2. No balance update without a ledger entry: at commit, an account's balance must equal the balance recorded by its
--    newest entry. Entry ids are handed out while the account row is locked, so the newest id is the latest movement.
CREATE OR REPLACE FUNCTION check_balance_has_ledger_entry() RETURNS trigger AS $$
DECLARE
    stored BIGINT;
    recorded BIGINT;
BEGIN
    SELECT balance_paise INTO stored FROM accounts WHERE id = NEW.id;
    IF NOT FOUND THEN
        RETURN NULL;
    END IF;
    SELECT balance_after_paise INTO recorded FROM ledger_entries WHERE account_id = NEW.id ORDER BY id DESC LIMIT 1;
    IF stored <> COALESCE(recorded, 0) THEN
        RAISE EXCEPTION 'account % has balance % but its ledger says %', NEW.id, stored, COALESCE(recorded, 0);
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER accounts_balance_matches_ledger
    AFTER INSERT OR UPDATE OF balance_paise ON accounts
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION check_balance_has_ledger_entry();

-- 3. Emptying the two append-only tables needs an explicit switch, which only the public demo's daily reset sets.
CREATE OR REPLACE FUNCTION prevent_truncate() RETURNS trigger AS $$
BEGIN
    IF COALESCE(current_setting('securepay.allow_truncate', TRUE), '') <> 'on' THEN
        RAISE EXCEPTION '% is append-only', TG_TABLE_NAME;
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER audit_logs_no_truncate BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION prevent_truncate();
CREATE TRIGGER ledger_entries_no_truncate BEFORE TRUNCATE ON ledger_entries
    FOR EACH STATEMENT EXECUTE FUNCTION prevent_truncate();

-- System funding account used as the counterparty leg of every top-up.
ALTER TABLE accounts
    ADD COLUMN account_kind VARCHAR(20) NOT NULL DEFAULT 'CUSTOMER';

ALTER TABLE accounts
    ADD CONSTRAINT chk_accounts_kind CHECK (account_kind IN ('CUSTOMER', 'FUNDING'));

ALTER TABLE accounts
    ADD CONSTRAINT chk_accounts_customer_balance CHECK (account_kind <> 'CUSTOMER' OR balance >= 0);

INSERT INTO accounts (id, owner_name, currency, balance, status, version, created_at, updated_at, account_kind)
VALUES ('00000000-0000-0000-0000-000000000001', 'External funding', 'EUR', 0.0000, 'ACTIVE', 0,
        CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'FUNDING');

-- Backfill: top-ups written before this migration have a single CREDIT row.
-- Add the missing DEBIT on the funding account for each of those transactions.
INSERT INTO ledger_entries (id, transaction_id, account_id, entry_type, amount, currency, balance_after, reference, created_at)
SELECT gen_random_uuid(),
       legacy.transaction_id,
       '00000000-0000-0000-0000-000000000001',
       'DEBIT',
       legacy.amount,
       legacy.currency,
       -SUM(legacy.amount) OVER (ORDER BY legacy.created_at, legacy.id),
       legacy.reference,
       legacy.created_at
FROM ledger_entries legacy
WHERE legacy.entry_type = 'CREDIT'
  AND (SELECT COUNT(*) FROM ledger_entries same_tx WHERE same_tx.transaction_id = legacy.transaction_id) = 1;

UPDATE accounts
SET balance = -(SELECT COALESCE(SUM(amount), 0)
                FROM ledger_entries
                WHERE account_id = '00000000-0000-0000-0000-000000000001'
                  AND entry_type = 'DEBIT')
WHERE id = '00000000-0000-0000-0000-000000000001';

-- OffPay V2: settlement engine support.
--  * journal tx types: P2P_SETTLEMENT and OFFLINE_LOCK
--  * idempotency statuses renamed: IN_PROGRESS -> PROCESSING, COMPLETED -> SETTLED

ALTER TABLE journal_entries DROP CONSTRAINT ck_journal_tx_type;
ALTER TABLE journal_entries ADD CONSTRAINT ck_journal_tx_type CHECK (tx_type IN (
    'P2P_ONLINE', 'P2P_OFFLINE', 'P2P_SETTLEMENT', 'OFFLINE_LOCK', 'TOP_UP', 'WITHDRAWAL', 'REVERSAL'));

ALTER TABLE idempotency_records DROP CONSTRAINT ck_idem_terminal_has_response;
ALTER TABLE idempotency_records DROP CONSTRAINT ck_idem_status;

UPDATE idempotency_records SET status = 'PROCESSING' WHERE status = 'IN_PROGRESS';
UPDATE idempotency_records SET status = 'SETTLED'    WHERE status = 'COMPLETED';

ALTER TABLE idempotency_records ALTER COLUMN status SET DEFAULT 'PROCESSING';
ALTER TABLE idempotency_records ADD CONSTRAINT ck_idem_status
    CHECK (status IN ('PROCESSING', 'SETTLED', 'FAILED'));
ALTER TABLE idempotency_records ADD CONSTRAINT ck_idem_terminal_has_response
    CHECK (status = 'PROCESSING' OR response_code IS NOT NULL);

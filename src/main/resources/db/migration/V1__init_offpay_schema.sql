-- OffPay V1: core accounts, devices, offline allowances, double-entry ledger,
-- idempotency store and quarantine store.

-- ---------------------------------------------------------------------------
-- accounts
-- ---------------------------------------------------------------------------
CREATE TABLE accounts (
    id                 UUID          NOT NULL DEFAULT gen_random_uuid(),
    handle             VARCHAR(64)   NOT NULL,
    currency           CHAR(3)       NOT NULL,
    available_balance  NUMERIC(19,4) NOT NULL DEFAULT 0,
    offline_locked_cap NUMERIC(19,4) NOT NULL DEFAULT 0,
    status             VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
    version            BIGINT        NOT NULL DEFAULT 0,
    created_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT pk_accounts PRIMARY KEY (id),
    CONSTRAINT uq_accounts_handle UNIQUE (handle),
    CONSTRAINT ck_accounts_currency CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT ck_accounts_available_balance CHECK (available_balance >= 0),
    CONSTRAINT ck_accounts_offline_locked_cap CHECK (offline_locked_cap >= 0),
    CONSTRAINT ck_accounts_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED'))
);

-- ---------------------------------------------------------------------------
-- registered_devices
-- ---------------------------------------------------------------------------
CREATE TABLE registered_devices (
    device_id       UUID        NOT NULL,
    account_id      UUID        NOT NULL,
    public_key_pem  TEXT        NOT NULL,
    key_algorithm   VARCHAR(16) NOT NULL,
    last_seen_nonce BIGINT      NOT NULL DEFAULT 0,
    active          BOOLEAN     NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_registered_devices PRIMARY KEY (device_id),
    CONSTRAINT fk_devices_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT ck_devices_last_seen_nonce CHECK (last_seen_nonce >= 0),
    CONSTRAINT ck_devices_key_algorithm CHECK (key_algorithm IN ('ECDSA_P256', 'ED25519', 'RSA_2048'))
);
CREATE INDEX idx_devices_account ON registered_devices (account_id);

-- ---------------------------------------------------------------------------
-- offline_allowances
-- ---------------------------------------------------------------------------
CREATE TABLE offline_allowances (
    lock_id          UUID          NOT NULL DEFAULT gen_random_uuid(),
    account_id       UUID          NOT NULL,
    device_id        UUID          NOT NULL,
    allocated_amount NUMERIC(19,4) NOT NULL,
    remaining_amount NUMERIC(19,4) NOT NULL,
    expires_at       TIMESTAMPTZ   NOT NULL,
    status           VARCHAR(16)   NOT NULL DEFAULT 'ACTIVE',
    created_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT pk_offline_allowances PRIMARY KEY (lock_id),
    CONSTRAINT fk_allowances_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT fk_allowances_device FOREIGN KEY (device_id) REFERENCES registered_devices (device_id),
    CONSTRAINT ck_allowances_allocated CHECK (allocated_amount > 0),
    CONSTRAINT ck_allowances_remaining_nonneg CHECK (remaining_amount >= 0),
    CONSTRAINT ck_allowances_remaining_le_allocated CHECK (remaining_amount <= allocated_amount),
    CONSTRAINT ck_allowances_status CHECK (status IN ('ACTIVE', 'EXHAUSTED', 'EXPIRED', 'REVOKED'))
);
CREATE INDEX idx_allowances_account_status ON offline_allowances (account_id, status);
CREATE INDEX idx_allowances_device_status ON offline_allowances (device_id, status);
CREATE INDEX idx_allowances_active_expiry ON offline_allowances (expires_at) WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------------------
-- journal_entries (append-only)
-- ---------------------------------------------------------------------------
CREATE TABLE journal_entries (
    journal_id          UUID        NOT NULL DEFAULT gen_random_uuid(),
    idempotency_key     UUID        NOT NULL,
    tx_type             VARCHAR(24) NOT NULL,
    sender_account_id   UUID        NOT NULL,
    receiver_account_id UUID        NOT NULL,
    currency            CHAR(3)     NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_journal_entries PRIMARY KEY (journal_id),
    CONSTRAINT uq_journal_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT fk_journal_sender FOREIGN KEY (sender_account_id) REFERENCES accounts (id),
    CONSTRAINT fk_journal_receiver FOREIGN KEY (receiver_account_id) REFERENCES accounts (id),
    CONSTRAINT ck_journal_tx_type CHECK (tx_type IN ('P2P_ONLINE', 'P2P_OFFLINE', 'TOP_UP', 'WITHDRAWAL', 'REVERSAL')),
    CONSTRAINT ck_journal_distinct_parties CHECK (sender_account_id <> receiver_account_id),
    CONSTRAINT ck_journal_currency CHECK (currency ~ '^[A-Z]{3}$')
);
CREATE INDEX idx_journal_sender ON journal_entries (sender_account_id, created_at DESC);
CREATE INDEX idx_journal_receiver ON journal_entries (receiver_account_id, created_at DESC);

-- ---------------------------------------------------------------------------
-- ledger_postings (append-only)
-- ---------------------------------------------------------------------------
CREATE TABLE ledger_postings (
    posting_id    UUID          NOT NULL DEFAULT gen_random_uuid(),
    journal_id    UUID          NOT NULL,
    account_id    UUID          NOT NULL,
    entry_side    VARCHAR(6)    NOT NULL,
    amount        NUMERIC(19,4) NOT NULL,
    signed_delta  NUMERIC(19,4) NOT NULL,
    balance_after NUMERIC(19,4) NOT NULL,
    created_at    TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT pk_ledger_postings PRIMARY KEY (posting_id),
    CONSTRAINT fk_postings_journal FOREIGN KEY (journal_id) REFERENCES journal_entries (journal_id),
    CONSTRAINT fk_postings_account FOREIGN KEY (account_id) REFERENCES accounts (id),
    CONSTRAINT ck_postings_entry_side CHECK (entry_side IN ('DEBIT', 'CREDIT')),
    CONSTRAINT ck_postings_amount_positive CHECK (amount > 0),
    CONSTRAINT ck_postings_balance_after CHECK (balance_after >= 0),
    CONSTRAINT ck_postings_signed_delta CHECK (
        (entry_side = 'DEBIT'  AND signed_delta = -amount) OR
        (entry_side = 'CREDIT' AND signed_delta =  amount)
    )
);
CREATE INDEX idx_postings_journal ON ledger_postings (journal_id);
CREATE INDEX idx_postings_account_created ON ledger_postings (account_id, created_at DESC);

-- Ledger immutability: no UPDATE or DELETE on journal_entries / ledger_postings.
CREATE FUNCTION forbid_ledger_mutation() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION '% on % is not permitted: the ledger is append-only', TG_OP, TG_TABLE_NAME
        USING ERRCODE = '55000';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_journal_entries_immutable
    BEFORE UPDATE OR DELETE ON journal_entries
    FOR EACH ROW EXECUTE FUNCTION forbid_ledger_mutation();

CREATE TRIGGER trg_ledger_postings_immutable
    BEFORE UPDATE OR DELETE ON ledger_postings
    FOR EACH ROW EXECUTE FUNCTION forbid_ledger_mutation();

-- Double-entry invariant: postings of a journal must net to zero at commit time.
CREATE FUNCTION enforce_balanced_journal() RETURNS trigger AS $$
DECLARE
    v_net NUMERIC(19,4);
BEGIN
    SELECT COALESCE(SUM(signed_delta), 0) INTO v_net
      FROM ledger_postings
     WHERE journal_id = NEW.journal_id;

    IF v_net <> 0 THEN
        RAISE EXCEPTION 'Unbalanced journal %: net delta is %', NEW.journal_id, v_net
            USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_ledger_postings_balanced
    AFTER INSERT ON ledger_postings
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW EXECUTE FUNCTION enforce_balanced_journal();

-- ---------------------------------------------------------------------------
-- idempotency_records
-- ---------------------------------------------------------------------------
CREATE TABLE idempotency_records (
    idempotency_key  UUID        NOT NULL,
    sender_device_id UUID        NOT NULL,
    tx_nonce         BIGINT      NOT NULL,
    payload_sha256   CHAR(64)    NOT NULL,
    status           VARCHAR(16) NOT NULL DEFAULT 'IN_PROGRESS',
    journal_id       UUID,
    response_code    INTEGER,
    response_body    JSONB,
    expires_at       TIMESTAMPTZ NOT NULL,
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT pk_idempotency_records PRIMARY KEY (idempotency_key),
    CONSTRAINT uq_idem_device_nonce UNIQUE (sender_device_id, tx_nonce),
    CONSTRAINT fk_idem_device FOREIGN KEY (sender_device_id) REFERENCES registered_devices (device_id),
    CONSTRAINT fk_idem_journal FOREIGN KEY (journal_id) REFERENCES journal_entries (journal_id),
    CONSTRAINT ck_idem_nonce_positive CHECK (tx_nonce > 0),
    CONSTRAINT ck_idem_payload_sha256 CHECK (payload_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT ck_idem_status CHECK (status IN ('IN_PROGRESS', 'COMPLETED', 'FAILED')),
    CONSTRAINT ck_idem_response_code CHECK (response_code IS NULL OR response_code BETWEEN 100 AND 599),
    CONSTRAINT ck_idem_terminal_has_response CHECK (status = 'IN_PROGRESS' OR response_code IS NOT NULL)
);
CREATE INDEX idx_idem_expires_at ON idempotency_records (expires_at);

-- ---------------------------------------------------------------------------
-- quarantined_transactions
-- idempotency_key / sender_device_id are intentionally NOT foreign keys: a malformed or
-- forged packet may reference identifiers that do not exist yet we must still retain it.
-- ---------------------------------------------------------------------------
CREATE TABLE quarantined_transactions (
    quarantine_id         UUID         NOT NULL DEFAULT gen_random_uuid(),
    idempotency_key       UUID,
    sender_device_id      UUID,
    relay_peer_id         VARCHAR(128),
    reason_code           VARCHAR(48)  NOT NULL,
    reason_detail         TEXT,
    raw_envelope_json     JSONB        NOT NULL,
    ai_risk_score         INTEGER,
    ai_classification     VARCHAR(48),
    ai_recommended_action VARCHAR(48),
    ai_rationale          TEXT,
    s3_archive_key        VARCHAR(512),
    resolution_status     VARCHAR(24)  NOT NULL DEFAULT 'PENDING_REVIEW',
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT now(),
    resolved_at           TIMESTAMPTZ,
    CONSTRAINT pk_quarantined_transactions PRIMARY KEY (quarantine_id),
    CONSTRAINT ck_quarantine_reason_code CHECK (reason_code IN (
        'INVALID_SIGNATURE', 'NONCE_REPLAY', 'NONCE_GAP', 'PAYLOAD_HASH_MISMATCH',
        'IDEMPOTENCY_CONFLICT', 'DEVICE_INACTIVE', 'ALLOWANCE_EXPIRED',
        'ALLOWANCE_EXCEEDED', 'CURRENCY_MISMATCH', 'MALFORMED_ENVELOPE', 'HIGH_RISK_SCORE')),
    CONSTRAINT ck_quarantine_ai_risk_score CHECK (ai_risk_score IS NULL OR ai_risk_score BETWEEN 0 AND 100),
    CONSTRAINT ck_quarantine_resolution_status CHECK (resolution_status IN (
        'PENDING_REVIEW', 'RELEASED', 'REJECTED', 'ESCALATED')),
    CONSTRAINT ck_quarantine_resolved_at CHECK (resolution_status = 'PENDING_REVIEW' OR resolved_at IS NOT NULL)
);
CREATE INDEX idx_quarantine_status_created ON quarantined_transactions (resolution_status, created_at DESC);
CREATE INDEX idx_quarantine_idempotency_key ON quarantined_transactions (idempotency_key);
CREATE INDEX idx_quarantine_sender_device ON quarantined_transactions (sender_device_id);

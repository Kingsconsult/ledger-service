-- Accounts hold a maintained balance; the ledger_entry table is the immutable audit trail.
CREATE TABLE account (
    id            BIGSERIAL PRIMARY KEY,
    owner_name    VARCHAR(120)   NOT NULL,
    -- VARCHAR, not CHAR: CHAR is blank-padded (bpchar) and would not match the
    -- varchar Hibernate maps a String to, which ddl-auto=validate rejects at startup.
    currency      VARCHAR(3)     NOT NULL,
    balance       NUMERIC(19, 4) NOT NULL DEFAULT 0,
    version       BIGINT         NOT NULL DEFAULT 0,
    created_at    TIMESTAMPTZ    NOT NULL DEFAULT now(),

    -- A balance can never go negative. Enforced by the DB, not just the app:
    -- even a bug in application code cannot corrupt the ledger.
    CONSTRAINT chk_balance_non_negative CHECK (balance >= 0)
);

-- One row per transfer request. The idempotency_key is UNIQUE, which is what makes
-- retries safe: a duplicate request cannot insert a second transfer.
CREATE TABLE transfer (
    id               BIGSERIAL PRIMARY KEY,
    idempotency_key  VARCHAR(80)    NOT NULL,
    source_id        BIGINT         NOT NULL REFERENCES account (id),
    destination_id   BIGINT         NOT NULL REFERENCES account (id),
    amount           NUMERIC(19, 4) NOT NULL,
    currency         VARCHAR(3)     NOT NULL,
    created_at       TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT uq_transfer_idempotency_key UNIQUE (idempotency_key),
    CONSTRAINT chk_amount_positive CHECK (amount > 0),
    CONSTRAINT chk_different_accounts CHECK (source_id <> destination_id)
);

-- Double-entry: every transfer writes exactly two rows here (one DEBIT, one CREDIT)
-- whose signed amounts sum to zero. Money is never created or destroyed.
CREATE TABLE ledger_entry (
    id             BIGSERIAL PRIMARY KEY,
    transfer_id    BIGINT         NOT NULL REFERENCES transfer (id),
    account_id     BIGINT         NOT NULL REFERENCES account (id),
    entry_type     VARCHAR(6)     NOT NULL,
    amount         NUMERIC(19, 4) NOT NULL,
    balance_after  NUMERIC(19, 4) NOT NULL,
    created_at     TIMESTAMPTZ    NOT NULL DEFAULT now(),

    CONSTRAINT chk_entry_type CHECK (entry_type IN ('DEBIT', 'CREDIT')),
    CONSTRAINT chk_entry_amount_positive CHECK (amount > 0)
);

CREATE INDEX idx_ledger_entry_account ON ledger_entry (account_id, created_at DESC);
CREATE INDEX idx_transfer_source ON transfer (source_id);
CREATE INDEX idx_transfer_destination ON transfer (destination_id);

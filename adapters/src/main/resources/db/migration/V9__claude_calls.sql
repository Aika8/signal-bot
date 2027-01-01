-- D-014: the hard cap on Claude spend. Every attempt is a row, written before the HTTP call.

CREATE TABLE claude_calls (
    id                 BIGSERIAL      PRIMARY KEY,
    bucket             VARCHAR(16)    NOT NULL,   -- SIGNALS | SCAN
    purpose            VARCHAR(16)    NOT NULL,   -- VERDICT | REVIEW | SCAN
    symbol             VARCHAR(32),
    model              VARCHAR(64)    NOT NULL,
    budget_key         VARCHAR(64)    NOT NULL,   -- SIGNALS: the America/New_York date; SCAN: the scan's own key
    status             VARCHAR(12)    NOT NULL,   -- RESERVED | SETTLED | RELEASED | UNKNOWN | DRY_RUN
    reserved_usd       NUMERIC(14, 6) NOT NULL DEFAULT 0,   -- worst case, reserved before the call
    actual_usd         NUMERIC(14, 6),            -- from the answer's usage; only when SETTLED
    estimated_usd      NUMERIC(14, 6),            -- only for DRY_RUN; null when it could not be estimated
    cap_would_stop     BOOLEAN,                   -- only for DRY_RUN: the cap would have refused this call
    input_tokens       BIGINT,
    output_tokens      BIGINT,
    cache_write_tokens BIGINT,
    cache_read_tokens  BIGINT,
    created_at         TIMESTAMPTZ    NOT NULL,
    finished_at        TIMESTAMPTZ
);
CREATE INDEX idx_claude_calls_budget ON claude_calls (bucket, budget_key);
CREATE INDEX idx_claude_calls_created_at ON claude_calls (created_at);

-- One row per budget: the lock that serialises reservations, and what the operator was told. Each column holds the
-- limit in force at that moment, so a budget raised in the configuration opens again and is reported again.
CREATE TABLE claude_budgets (
    bucket             VARCHAR(16)    NOT NULL,
    budget_key         VARCHAR(64)    NOT NULL,
    cap_reached_usd    NUMERIC(14, 6),   -- the whole cap (USD) that was reached
    cap_told_usd       NUMERIC(14, 6),   -- the whole cap (USD) the operator was told about
    shared_reached_usd NUMERIC(14, 6),   -- the part open to symbols not held (USD) that was used up
    shared_told_usd    NUMERIC(14, 6),
    PRIMARY KEY (bucket, budget_key)
);

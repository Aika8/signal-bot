-- D-018: Claude's review of the market scan's shortlist, the operator's answers and the approved watchlist.

-- One row per stay of a symbol on the list, so its history is kept.
CREATE TABLE watchlist (
    id          BIGSERIAL    PRIMARY KEY,
    symbol      VARCHAR(32)  NOT NULL,
    company     TEXT         NOT NULL,
    sector      VARCHAR(32)  NOT NULL,
    scan_run_id BIGINT       REFERENCES scan_run (id),
    added_at    TIMESTAMPTZ  NOT NULL,
    removed_at  TIMESTAMPTZ
);
CREATE UNIQUE INDEX idx_watchlist_active ON watchlist (symbol) WHERE removed_at IS NULL;

-- What became of each shortlisted stock. Prices of the same day are in scan_candidate and scan_run (SPY).
CREATE TABLE scan_pick (
    id         BIGSERIAL    PRIMARY KEY,
    run_id     BIGINT       NOT NULL REFERENCES scan_run (id),
    symbol     VARCHAR(32)  NOT NULL,
    role       VARCHAR(8)   NOT NULL,   -- PROPOSED | REJECTED (by Claude) | CONTROL (drawn at random)
    company    TEXT         NOT NULL,
    sector     VARCHAR(32)  NOT NULL,
    reason     TEXT         NOT NULL,
    risk       TEXT,                    -- PROPOSED only
    replaces   VARCHAR(32),             -- PROPOSED in a weekly review: the symbol it takes the place of
    state      VARCHAR(8),              -- PROPOSED only: PENDING | APPROVED | DECLINED | EXPIRED
    created_at TIMESTAMPTZ  NOT NULL,
    decided_at TIMESTAMPTZ,
    UNIQUE (run_id, symbol, role)
);
CREATE INDEX idx_scan_pick_pending ON scan_pick (run_id) WHERE state = 'PENDING';

-- D-017: the weekly market scan. Every run and every stock that got past price and turnover is kept,
-- shortlisted or not, so that the choice can be checked against later prices.

CREATE TABLE scan_run (
    id            BIGSERIAL      PRIMARY KEY,
    run_key       VARCHAR(40)    NOT NULL UNIQUE,
    started_by    VARCHAR(8)     NOT NULL,   -- CRON | MANUAL
    status        VARCHAR(8)     NOT NULL,   -- RUNNING | DONE | FAILED
    reason        TEXT,                      -- why it failed
    started_at    TIMESTAMPTZ    NOT NULL,
    finished_at   TIMESTAMPTZ,
    session_date  DATE,                      -- the trading day whose close was used
    total_kzt     NUMERIC(20, 4),            -- wallet value the sizes were computed from
    usd_kzt       NUMERIC(20, 6),
    spy_close     NUMERIC(20, 6),            -- the market on that day, for comparison
    thresholds    JSONB          NOT NULL,
    counts        JSONB                      -- symbols per stage, and what the non-common listings were
);

CREATE TABLE scan_candidate (
    run_id             BIGINT         NOT NULL REFERENCES scan_run (id),
    symbol             VARCHAR(32)    NOT NULL,
    company            TEXT           NOT NULL,
    financial_status   VARCHAR(4),               -- Nasdaq's letter: N normal, D deficient, E late filings, ...
    sector             VARCHAR(32),
    close              NUMERIC(20, 6),
    turnover_usd       NUMERIC(24, 2),
    atr                NUMERIC(20, 6),
    atr_pct            NUMERIC(8, 2),
    one_share_risk_kzt NUMERIC(20, 2),           -- one share at the 2 x ATR stop, fees included
    one_r_kzt          NUMERIC(20, 2),           -- 1R of the wallet at that moment
    quantity           BIGINT,                   -- shares the live sizing would buy at that stop
    stage              VARCHAR(16)    NOT NULL,  -- where it stopped (ScanStage)
    reason             TEXT           NOT NULL,
    shortlisted        BOOLEAN        NOT NULL,
    PRIMARY KEY (run_id, symbol)
);
CREATE INDEX idx_scan_candidate_symbol ON scan_candidate (symbol);

-- Finnhub company profiles, asked again after signalbot.scan.profile-cache-days.
CREATE TABLE company_profile (
    symbol     VARCHAR(32)  PRIMARY KEY,
    name       TEXT         NOT NULL,
    industry   TEXT         NOT NULL,
    country    TEXT         NOT NULL,
    fetched_at TIMESTAMPTZ  NOT NULL
);

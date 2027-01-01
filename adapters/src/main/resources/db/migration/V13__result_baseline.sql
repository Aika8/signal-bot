-- D-019: where the comparison with SPY starts. One row, written once at the first live run and never changed.
CREATE TABLE result_baseline (
    id           INTEGER        PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    started_at   TIMESTAMPTZ    NOT NULL,
    session_date DATE           NOT NULL,   -- the last completed US session before the start
    equity_kzt   NUMERIC(20, 4) NOT NULL,   -- total value of the paper wallet at the start
    spy_close    NUMERIC(20, 6) NOT NULL,   -- SPY's price at that close, as it was traded
    usd_kzt      NUMERIC(20, 6) NOT NULL
);

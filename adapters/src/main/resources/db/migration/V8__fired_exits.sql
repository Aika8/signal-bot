-- D-013: a stop or trailing exit that fired, written before its guard is deleted and removed once its SELL is submitted.
-- A row left here at start-up is an exit that a restart interrupted.
CREATE TABLE fired_exits (
    symbol          VARCHAR(32)    PRIMARY KEY,
    exit_type       VARCHAR(16)    NOT NULL,   -- EXIT_STOP | EXIT_TP | EXIT_TRAIL
    trigger_price   NUMERIC(20, 6) NOT NULL,
    level           NUMERIC(20, 6),
    suggested_limit NUMERIC(20, 6),
    fired_at        TIMESTAMPTZ    NOT NULL
);

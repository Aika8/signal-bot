-- D-016: the official KZT rates read once a day, and the rate each paper trade was booked with.
CREATE TABLE fx_rates (
    id         BIGSERIAL      PRIMARY KEY,
    currency   VARCHAR(3)     NOT NULL,
    rate_date  DATE           NOT NULL,           -- the day the source states, not the day it was read
    rate       NUMERIC(20, 6) NOT NULL CHECK (rate > 0),   -- KZT for one unit
    source     VARCHAR(16)    NOT NULL,           -- NBK
    fetched_at TIMESTAMPTZ    NOT NULL,
    CONSTRAINT uq_fx_rates UNIQUE (currency, rate_date, source)
);

-- NULL on trades booked before this migration; fx_date is also NULL for the configured (FIXED) rate.
ALTER TABLE paper_trade
    ADD COLUMN fx_rate   NUMERIC(20, 6),
    ADD COLUMN fx_date   DATE,
    ADD COLUMN fx_source VARCHAR(16);

# signal-bot

A personal **signal service**. External feeds trigger it; it builds context from a
portfolio, asks Claude for a verdict, pushes the verdict to Telegram, and executes
it in a **paper wallet**.

> **No real orders, ever.** This service has no "place order" capability and no
> port for one. Execution is simulated end to end. The only writes to a real
> brokerage would live in a separate private module (see below), and even that is
> read-only in this project's design.

## Architecture

Hexagonal, three Gradle modules:

| Module        | Responsibility                                                        |
|---------------|-----------------------------------------------------------------------|
| `domain`      | Pure records and **port interfaces**. No framework, no I/O.           |
| `application` | Use cases and policies: risk limits, trigger engine, orchestration.   |
| `adapters`    | Inbound/outbound adapters + Spring Boot bootstrap + Flyway migrations. |

Dependencies point inward: `adapters → application → domain`. The domain knows
nothing about Spring, HTTP, or SQL.

### Ports (in `domain`)

- `PortfolioReader` → `Portfolio` (positions, total value in KZT, FX rates, asOf)
- `CashReader` → cash balances per currency (balance, KZT value, reserved by open BUYs)
- `MarketDataFeed` → live `PriceTick` stream + snapshot (last price, prior close)
- `PriceHistory` → completed daily bars (input for ATR)
- `NewsFeed` / `EarningsCalendar` → news since a timestamp; upcoming earnings
- `MarketClock` → is-open / next-open / next-close per venue
- `DecisionEngine` → `Verdict` (BUY/SELL/HOLD, sizing, stop, take-profit, confidence)
- `Notifier` → send a verdict + context summary
- `PaperWallet` → apply a verdict as a simulated fill

### Flow

```
feeds (price / news / earnings)
      │  trigger engine (application)
      ▼
assemble DecisionContext (portfolio + cash + news + snapshot)
      │
      ▼
DecisionEngine (Claude)  ──►  Verdict
      │
      ├─► stop + size from the stop (code, in application)  ──►  no ATR / size < 1? REJECTED
      ├─► risk limits (hard-coded, in application)  ──►  REJECTED? explain on Telegram
      │
      ├─► Notifier (Telegram)
      └─► PaperWallet (simulated fill, ledger, P&L)
```

## The private-adapter rule

This repository is **public**. No employer/internal service names, endpoint paths,
DTO names, or comments may appear anywhere in it.

The adapter that talks to a real brokerage lives in a **separate, git-ignored**
module, `adapter-broker-private/`. Only a README stub is kept here. That module
implements the public ports `PortfolioReader` and `CashReader` and nothing else;
the public code depends on the interfaces, never on the adapter. The project
builds and runs fully without it, using paper/stub implementations.

## Tech stack

Java 21 · Spring Boot 3 · Gradle (Kotlin DSL) · PostgreSQL · Flyway ·
JUnit 5 + Testcontainers · Resilience4j (retry + circuit breaker on every external call).

## Running

Prerequisites: JDK 21, Docker.

```bash
cp .env.example .env         # fill in secrets; .env is git-ignored
docker compose up -d         # start PostgreSQL
./gradlew build              # compile + run tests
```

All secrets are read from environment variables. Never commit `.env`.

## Risk limits (defaults)

Enforced in code (`application/.../risk`), not in the prompt:

- Risk per trade 1% of total value (1R), hard cap 2% ([D-003](DECISIONS.md#d-003--position-size-is-computed-by-code-from-the-stop-2026-11-14))
- Max 2 executed trades per Almaty calendar day — every filled paper trade counts, BUY or SELL, including a
  stop or trailing exit (a trade still waiting for its fill counts too); a SELL of a held position at or below the
  average entry is not limited by it (it still counts)
- Minimum holding period 24h before a gain-taking SELL (a SELL above the average entry), counted from when
  the position was opened; a SELL at or below the average entry and the exit guard's SELLs are not held back
- Max 30% of total value in one symbol — this now **caps the size** instead of rejecting the verdict
- Max 5 open positions
- Daily loss stop at −3%: the realised P&L of the Almaty day (gross of fees and tax) ÷ total value now;
  at −3% or below, new BUYs are REJECTED until 00:00 Almaty. Unrealised losses of open positions do not count.

A verdict that violates a limit is logged as REJECTED and the Telegram message
says why.

### Stop and position size (risk in R)

Claude does not choose the size; code does, from the stop
([D-002](DECISIONS.md#d-002--buy-without-a-usable-stop-gets-an-atr-stop-shown-to-the-operator-2026-11-14),
[D-003](DECISIONS.md#d-003--position-size-is-computed-by-code-from-the-stop-2026-11-14)):

- **Stop.** `ATR(14)` with Wilder's smoothing on daily bars (`Atr`). Claude's stop is kept if it lies
  1.5–3 ATR below the entry; otherwise (missing, tighter or wider) it is replaced by `entry − 2 × ATR`. No ATR
  → the BUY is REJECTED. The stop is never moved down after entry.
- **Size from the stop.** `1R = total value × 1%`; `qty = floor((1R − estimated round-trip fees) / (entry − stop))`
  in KZT (fees from `FeeModel`, FX from `FxConverter`), then capped by Claude's quantity (Claude may only lower
  the size), the 30% concentration cap and available cash. Whole shares only; a size below one share is
  REJECTED.
- **Shown to the operator.** The Telegram prompt shows the stop, its source (`CLAUDE` / `ATR`), Claude's
  original stop when replaced, and 1R. Pressing **Skipped** is the way to refuse the stop: a BUY never runs
  without one.
- **Results in R.** 1R and the risk per share are stored on the execution; each closed trade stores its
  realised result in R, and the nightly review shows the trades in R and the expectancy
  `E = P(win)·avgWin − P(loss)·avgLoss`.

A stop is not a guaranteed exit: paper exits fill at the operator's (or last) price, so a gap can make the
realised loss larger than 1R. That is recorded, not clipped.

### What a paper fill books

`PaperWalletImpl` books each paper fill; today's behaviour, as the code does it:

- **Cash** is held in KZT. The notional (fill price × quantity) is converted by `FxConverter`
  at the rate in use (next section), not a live rate; every amount of one booking uses the same rate, and the trade
  stores it (`paper_trade.fx_rate`, `fx_date`, `fx_source`). A BUY takes notional + fee from cash; a SELL adds
  notional − fee.
- **Fee** (`FeeModel`): for a US position `fee-per-share-usd × quantity + fee-per-order-usd` (defaults 0.005 USD
  per share + 1.00 USD per order; the broker's public tariff without a subscription is 0.15 + 1.00: set
  `FEE_PER_SHARE_USD=0.15`, as `.env.example` does), converted to KZT at the same rate; for a non-US position
  `fee-rate` (0.1 %) of the KZT notional.
- **Realized gain** on a SELL: `(fill price − average entry) × quantity`, converted at the SELL's rate for
  both legs, before fees: the currency gain or loss on the held amount is not in it, only in the total value. It is added to the Almaty day's realized P&L.
- **Tax**: `tax-rate` (10 %) of a positive realized gain, per SELL on its own: accrued in `tax_ledger`, not
  deducted from cash, not netted with losses or fees. A SELL at or below the average entry accrues no tax.
- **Rounding**: KZT amounts are stored to 4 decimals (half-up); messages and reviews show them to 2.

### Where the USD/KZT and EUR/KZT rates come from

`FX_SOURCE` ([D-016](DECISIONS.md#d-016--the-usdkzt-rate-comes-from-the-national-bank-and-the-fee-is-the-brokers-tariff-2026-12-28)):

- `fixed` (default): the constants `FX_USD_KZT` / `FX_EUR_KZT`. No network, never stale.
- `nbk` (recommended for real runs): the official rates of the National Bank of Kazakhstan, no key. Read at startup,
  in the morning (09:00) and at 18:00 Almaty, with up to three retries 30 minutes apart, and saved in `fx_rates`,
  so a restart while the bank's site is down continues with the last good rate. `/portfolio` shows the rate, its
  source and its day.
  - A rate whose own day is more than 5 calendar days ago (`signalbot.fx.max-age-days`) is **stale**: new BUYs are
    REJECTED with that date, one alert is sent; exits, SELLs and their bookings go on at that rate.
  - No rate ever read (empty table and a failed read): the service runs, every verdict is refused with
    "no FX rate read yet". The constants are never used instead.

The backtest (`screen` CLI) always uses the constants.

## Exits: the exit guard

Every filled BUY arms a guard (`ExitGuard`, persisted in `position_guards`) that watches the last trade price:

- **Stop** (`EXIT_STOP`) — the ATR or accepted Claude stop above.
- **Trailing take-profit** (`EXIT_TRAIL`,
  [D-004](DECISIONS.md#d-004--trailing-take-profit-2026-11-14)) — activates at `entry + 2R`; after that the best
  price is tracked and the exit fires when the price falls more than `1 × ATR(14)` below it. The exit becomes a
  SELL with a suggested limit `breakout price − 0.1 × ATR(14)` shown to the operator. The stop stays armed after
  activation. Best price and activation survive a restart.

Claude's `takeProfit` is logged for review but not used as an exit. All values above are **starting values**
(D-005): they change only through a backtest.

## Screener (`screen` CLI)

A one-off candidate screener, separate from the worker (its own entry point, not part of the worker's component
scan):

```bash
./gradlew screen
```

For each symbol in `screen.candidates` (`application.yml`) it reads the last price and daily bars from Alpaca and
the next earnings date from Finnhub, then prints a table — price, average daily volume, ATR% (Wilder's ATR(14),
the same `Atr` as the live path), next earnings, PASS/FAIL — sorted by ATR%. The PASS rule is in `ScreenMetrics`;
the price cap is `screen.max-price`. It makes live calls, so it needs the Alpaca and Finnhub keys.

## Market scan (`/scan`)

With `SCAN_ENABLED=true` the worker scans every US-listed common stock once a week (Saturday 12:00 Almaty) and whenever
the operator sends `/scan`, and answers with how many stocks stopped at each step and a shortlist by sector: turnover
≥ 300M USD a day, price ≥ 10 USD, ATR 2–4 %, one share fits 1R of the current wallet, top 3 by turnover in each of 11
sectors ([D-017](DECISIONS.md#d-017--a-weekly-scan-of-the-whole-market-gives-a-shortlist-2026-12-28)).

The scan itself changes nothing. After it Claude reviews the shortlist and proposes stocks in Telegram; the
watchlist changes only when you approve them (D-018, `/watchlist`). The first run is the slowest: it
asks Finnhub for every company profile at about 40 a minute; they are then cached for 90 days. Every run and candidate
is kept in `scan_run` and `scan_candidate`. Thresholds: `signalbot.scan.*` in `application.yml`.

If a message says "unknown sector: …", add that label to the `Sector` enum. If a foreign company's depositary receipt
gets through, add it to `ListingClassifier`.

## Database migrations

Flyway, in `adapters/src/main/resources/db/migration`. An applied migration is never edited; a change is a new
`V<n+1>__….sql`.

| Version | What it adds |
|---|---|
| V1 | Baseline: cash balances, paper positions and trades, tax ledger, daily P&L, decisions, daily reviews |
| V2 | Seed: the paper wallet's starting KZT cash |
| V3 | `position_guards`: stop / take-profit per held position |
| V4 | `executions`: the manual confirmation flow (PENDING → FILLED / SKIPPED / EXPIRED; a stop or trailing exit of held shares never expires in MANUAL, D-013) |
| V5 | Fee breakdown on each execution |
| V6 | `paper_trade.execution_id` with a unique index (idempotent fills) |
| V7 | ATR sizing (stop source, Claude's stop, ATR, risk per share, 1R, Claude's quantity, suggested limit), trailing state on `position_guards`, `paper_trade.result_r` (result in R) |
| V8 | `fired_exits`: a fired stop or trailing exit until its SELL is submitted, so a restart does not lose it |
| V9 | `claude_calls`: every Claude attempt with its reserved and real cost; `claude_budgets`: the lock and state of each cap |
| V10 | `fx_rates`: the official rate per currency and day; `paper_trade.fx_rate`, `fx_date`, `fx_source`: the rate a trade was booked with |
| V11 | `scan_run`, `scan_candidate`, `company_profile`: the market scan's log and its company cache |
| V12 | `watchlist`: the approved watchlist with its history; `scan_pick`: stocks proposed, rejected and drawn as the control group after each scan |
| V13 | `result_baseline`: where the comparison with SPY starts (one row) |

## Decisions

How a verdict becomes a trade is decided in [`DECISIONS.md`](DECISIONS.md):

- [D-001](DECISIONS.md#d-001--errors-are-not-data-2026-11-14-commit-c812e4b) — errors are not data
- [D-002](DECISIONS.md#d-002--buy-without-a-usable-stop-gets-an-atr-stop-shown-to-the-operator-2026-11-14) — ATR stop for a BUY
- [D-003](DECISIONS.md#d-003--position-size-is-computed-by-code-from-the-stop-2026-11-14) — position size from the stop
- [D-004](DECISIONS.md#d-004--trailing-take-profit-2026-11-14) — trailing take-profit
- [D-005](DECISIONS.md#d-005--parameters-are-not-tuned-by-hand-pending) — starting values change only through a backtest
- [D-014](DECISIONS.md#d-014--a-hard-cap-on-what-claude-may-cost-2026-12-28) — the hard cap on Claude spend
- [D-006](DECISIONS.md#d-006--no-new-buy-just-before-the-companys-earnings-2026-11-26-decided-without-aika) — no new
  BUY within 2 trading days of the company's earnings; **active only once task SB-020 is merged**
- [D-016](DECISIONS.md#d-016--the-usdkzt-rate-comes-from-the-national-bank-and-the-fee-is-the-brokers-tariff-2026-12-28) —
  the official USD/KZT rate, and the broker's fee
- [D-017](DECISIONS.md#d-017--a-weekly-scan-of-the-whole-market-gives-a-shortlist-2026-12-28) — weekly market scan and
  its shortlist
- [D-018](DECISIONS.md#d-018--claude-reviews-the-shortlist-once-and-only-the-operator-changes-the-watchlist-2026-12-28) —
  Claude's review of the shortlist and the approved watchlist
- [D-019](DECISIONS.md#d-019--the-reports-show-the-result-after-every-cost-next-to-spy-2026-12-28) — the result after fees, tax
  and Claude, next to SPY

## Increments

All four increments are implemented.

1. **Done** — Multi-module skeleton, domain model + ports, Flyway baseline,
   docker-compose, this README, unit tests for the risk limits.
2. **Done** — Paper wallet + Postgres adapters + Telegram `/portfolio`; Testcontainers integration test.
3. **Done** — Alpaca (IEX) + Finnhub adapters + trigger engine, with a dry-run mode that logs
   triggers without calling Claude.
4. **Done** — Claude decision engine + Telegram verdict push (`/pnl`) + nightly review.

## Going live

Everything is gated by flags in `.env` (copy from `.env.example`). Defaults are
**off** — the service starts in dry-run and never calls Claude or places paper trades.

| Flag | Effect when `true` |
|---|---|
| `DRY_RUN=false` | Triggers run the live path (decide → risk limits → paper fill → push) instead of just logging |
| `CLAUDE_ENABLED=true` + `ANTHROPIC_API_KEY` | Enables the Claude decision engine (`claude-opus-5-5`) and the nightly written review |
| `ALPACA_ENABLED=true` + `ALPACA_API_KEY` / `ALPACA_API_SECRET` | Live US price stream + snapshots + market clock |
| `FINNHUB_ENABLED=true` + `FINNHUB_TOKEN` | Company-news and earnings-calendar polling |
| `TELEGRAM_ENABLED=true` + `TELEGRAM_BOT_TOKEN` + `TELEGRAM_CHAT_ID` | Telegram bot (`/portfolio`, `/pnl`, `/scan`, `/watchlist`, `/result`) and verdict/review push |
| `FEE_PER_SHARE_USD=0.15` | The broker's public tariff (with the default 1.00 USD per order) instead of 0.005 USD per share |
| `FX_SOURCE=nbk` | Official USD/KZT and EUR/KZT rates once a day instead of the constants |
| `EXECUTION_MODE=AUTO` | Fills apply to the **paper** wallet automatically after `auto-fill-delay`, instead of waiting for a Telegram Executed/Skipped confirmation |
| `SCAN_ENABLED=true` | Weekly market scan and the `/scan` command (D-017); needs `ALPACA_ENABLED=true` and `FINNHUB_ENABLED=true`, or startup fails |
| `WATCHLIST=` (empty) | Watch the list approved in Telegram after a scan (D-018); symbols here override it |
| `AUTONOMOUS=true` | Autonomous paper mode (D-011): the one switch for the unattended loop — see below |

### What Claude may cost (D-014)

A hard cap in USD, checked in code before every call:

| Variable | Default | Meaning |
|---|---|---|
| `CLAUDE_SIGNALS_PER_DAY_USD` | `1.00` | Verdicts and the nightly review, per New York calendar day |
| `CLAUDE_HELD_RESERVE_USD` | `0.30` | The part of it kept for symbols you hold; `0` = no reserve |
| `CLAUDE_SCAN_USD` | `1.00` | One weekly scan |

When a cap is reached the bot says so once in Telegram and makes no more Claude calls until the next New York day.
Stops and trailing exits do not use Claude and keep working. Model prices are in `application.yml`
(`signalbot.claude.budget.prices`); check them when the model or Anthropic's price list changes.

**A free trial day:** with `DRY_RUN=true` and `CLAUDE_ENABLED=false` every trigger that would have asked Claude is
counted in `claude_calls` with an estimated cost, and the nightly review shows the total. With `CLAUDE_ENABLED=true`
the nightly review itself still makes one paid call.

### Autonomous paper mode (D-011)

`AUTONOMOUS=true` is a single switch for running the whole loop unattended on the **paper** wallet: triggers
(T1 price / T2 news / T3 earnings) → Claude verdict → code-side risk sizing → **AUTO** fill on the paper wallet →
journal in R (`paper_trade.result_r`, expectancy in the nightly review). It is **not** a new trade path — it ties the
existing flags together and keeps them coherent: when it is on, the service **refuses to start** unless
`CLAUDE_ENABLED=true`, `DRY_RUN=false` and `EXECUTION_MODE=AUTO`, with a startup message naming exactly what to set.
This stops a half-on state (triggers firing while executions sit in MANUAL, or Claude disabled) that would silently
stop trading. At startup it logs the posture and the current R track record, and a heartbeat
(`signalbot.autonomous.track-record-cron`, default every 6 h) logs liveness and the running R record.

**No real orders, ever.** The switch never enables a broker: there is no order-placing port, method or adapter
(enforced by `NoOrderPortTest`), and every fill books only the paper wallet. The one place a future real adapter
could attach is the `ExecutionService` fill chokepoint with `ExecutionMode`; it stays paper-only and is deliberately
not implemented. Real orders are a separate, explicit future decision, not a config flag.

The API key is read from the environment by the Anthropic SDK (`ANTHROPIC_API_KEY`);
it is never stored in code or config.

**Operational note:** `docker compose` auto-loads `.env`, but the app (plain `java -jar`)
does not. Keep `POSTGRES_PASSWORD` consistent between the two — either export it into
the app's environment to match `.env`, or align both to the same value.

A minimal live run:

```bash
cp .env.example .env        # then edit: set the flags above and the secrets
docker compose up -d        # Postgres
export $(grep -v '^#' .env | xargs)   # load .env into the app's environment
./gradlew :adapters:bootRun
```

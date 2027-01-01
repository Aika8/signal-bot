# Decisions

Design decisions that change how a verdict becomes a trade. Newest first;
pending decisions at the end.
Each entry: context, decision, why, consequences. Parameters marked
**starting value** are assumptions to be tuned by the backtest (see D-005), not
findings.

---

## D-019 — The reports show the result after every cost, next to SPY (2026-12-28)

Aika: "Reports must show profit after fees, tax and Claude cost, next to SPY for the same period."

**Decision.** A section computed by code in the daily and weekly reviews, and on demand with `/result`:
- **Start.** One row, `result_baseline` (V13), written once at the first live run (Claude and Alpaca on, dry run off,
  paper wallet): the wallet's value, SPY's close of the last completed session (today's from 16:20 New York) and the
  dollar rate, which must not be stale. Until the first trade a changed `PAPER_SEED_KZT` starts it anew. A start that
  fails is tried every 10 minutes, shown in `/result` and alerted once.
- **Bot** = value now − value at the start − tax accrued − Claude. Fees are out of the cash already, so they are shown
  but not subtracted twice. Tax is only accrued in `tax_ledger`, so it is subtracted here. Claude counts from its very
  first call, the choice of the first list included, at today's rate.
- **SPY** = the same tenge in SPY from the same close, dividends reinvested (Alpaca's `adjustment=all`), at the official
  rate then and now. Its change in USD is shown next to it, because most of the bot's money may sit in tenge and a move
  of the dollar would otherwise look like skill or the lack of it. SPY carries no fee and no tax here.
- A part that cannot be read makes the section "not available", never a number without that part (D-001).
- **Did the scan help?** From the second scan on, one line compares the proposed, the rejected and the random stocks with
  SPY since their scan (prices only, without dividends). The groups are compared inside each scan, then averaged over
  the scans, so a stock rejected every week does not count every week. A stock that has since fallen out on price or
  turnover has no price there, and a scan with a group
  left without prices is left out; how many of each is shown.

**Undo:** remove `ResultReport` from the two review jobs and `TelegramConfig`; the table can stay.

---

## D-018 — Claude reviews the shortlist once, and only the operator changes the watchlist (2026-12-28)

Aika: one Claude review of the ~30 stocks with recent news and earnings, pick 10, at most 2 per sector, a one-line reason
and the main risk for each, not ranked by recent price growth; she approves the list. Then a weekly scan: at most 2
replacements, never a stock she holds, each approved by her, everything proposed and rejected is logged.

**Decision.**
- After every finished scan (`/scan` or Saturday 12:00 Almaty) `PickReview` reads up to 5 headlines of 7 days and the
  earnings of ±30 days for each stock and asks Claude **one** question, paid from the scan's own cap (D-014).
- The prompt has **no price change of any period**, so there is no recent growth to rank by; headlines that only report
  a price move are to be ignored. Text from outside is marked as data (D-009).
- `PickRules` checks the answer in code: only shortlisted stocks, exactly 10 (fewer only if the sectors do not allow it),
  at most 2 per sector after the change, no held stock replaced. A broken answer is asked again once, then refused.
- More than 3 stocks without news or earnings: Claude is not asked at all (D-001).
- The answer waits in Telegram. The first list is approved as a whole, with a decline button per stock; a weekly change
  is approved one by one. Each answer is checked again against the list and the positions **of that moment**. A new
  review expires proposals that were never answered. `/watchlist` shows the list and asks again about what waits.
- Stored in `scan_pick` (V12): PROPOSED with reason, risk and the operator's answer, REJECTED with a reason, and CONTROL:
  10 stocks drawn at random from the same shortlist. If the picks do no better than those, the review adds nothing.
- `WATCHLIST` in the environment, now empty by default, still overrides the approved list. Held symbols are always
  watched.
- The price stream is checked every minute, off the scheduler thread, and opened again when the list changed, the
  connection was lost, or no price came for 5 minutes in market hours. Before, a lost connection stayed lost until a
  restart. Five failures in a row, lost and silent streams included, are told once.
- While `WATCHLIST` is set no review is paid for: its result would have no effect.
- "Held" means held in the paper wallet. With `PORTFOLIO_SOURCE=file` or `private` those positions are not protected
  from a replacement.

**Not taken:** letting an unanswered proposal pass by itself; asking Claude to score or rank; replacing a stock because
it fell. **Undo:** set `WATCHLIST`; `SCAN_ENABLED=false` stops both the scan and the review.

---

## D-017 — A weekly scan of the whole market gives a shortlist (2026-12-28)

Aika: replace the default 5-stock watchlist with a scan, reusing the existing screener. This step delivers the
shortlist and its log only: nothing is traded, no Claude is called and the watchlist does not change (a later step
reviews the shortlist, asks Aika and switches the list).

**Decision.** Once a week (Saturday 12:00 Almaty, after Friday's close) and on `/scan`, code goes through every US-listed
common stock (no OTC) and keeps those that meet, in this order, all bounds included:

1. common stock by the Nasdaq symbol file;
2. at least 30 daily bars, the newest of the last completed session;
3. price ≥ 10 USD;
4. average turnover (close × volume, 20 sessions) ≥ 300 million USD a day;
5. ATR(14) 2–4 % of the price;
6. one share fits 1R: the live sizing (`StopPolicy` 2 × ATR stop, `BuySizing`, fees, 30 % cap) at the wallet's current
   total value buys at least one share; the whole wallet counts as free cash;
7. the sector is known; one listing per company (the one with the larger turnover);
8. the top 3 by turnover in each of the 11 sectors: about 30, at most 33.

Recent price growth is not looked at anywhere. The thresholds (`signalbot.scan.*`) say what to look at; they are not
strategy starting values (D-005), and risk, stop and size stay those of the live path.

**What it changes in D-010.** Only the live shortlist: `price <= 250` is replaced by "one share fits 1R", and
`ADV >= 5M shares` by turnover in USD, which does not favour cheap shares. The backtest's rule R3, its universe and the
one-off `screen` CLI stay as they are.

**Common stock.** Alpaca's list does not say what a symbol is; Nasdaq Trader's public `nasdaqtraded.txt` flags ETFs and
test issues, and the security name tells the rest (warrants, rights, units, preferreds, notes, closed-end funds
including BDCs labelled so, depositary receipts, when-issued lines). Depositary receipts are not common stock and are
counted separately. The file calls many NYSE receipts "Common Stock" (Novo Nordisk, BP, Toyota) or nothing (TSMC): the
ones found by hand are listed in `ListingClassifier`; one missing there would pass. New York registry shares (ASML)
count as common stock.

**Complete data or no shortlist (D-001).** The scan fails with a reason, and makes no shortlist, when a source fails, the
symbol file is cut or too small, fewer than 90 % of the symbols come back with bars or 80 % with the last session's bar,
or SPY's newest bar is not of the last session in Alpaca's calendar (so holidays are not mistaken for gaps).

**Sectors** come from Finnhub `/stock/profile2`, only for the stocks that passed the price filters, cached for 90 days.
Its `finnhubIndustry` is an industry label; `Sector` maps it to 11 sectors. An unmapped label is rejected as "unknown
sector: …" and named in the message, so the table can be extended. **Not checked live:** the free plan's access to
`profile2` (a refusal fails the scan and says so) and the exact label spellings.

**Log.** `scan_run` keeps the inputs, thresholds, counts per stage and SPY's close; `scan_candidate` every stock that
passed price and turnover (and those without usable bars) with its numbers and the reason it stopped. That is what a
later check "did the scan help" needs; the thousands below price or turnover are only counted.

**It must not disturb the exits.** Spring has one scheduler thread, shared with the exit guard's safety net, so the scan
runs on a thread of its own, one at a time. It has its own rate limiters (40 of Finnhub's 60 calls a minute, 120 of
Alpaca's 200) and never uses the live circuit breakers, so a failing scan cannot open them.

**Undo:** `SCAN_ENABLED=false` (the default) switches off the job and `/scan`; the tables can stay.

---

## D-016 — The USD/KZT rate comes from the National Bank, and the fee is the broker's tariff (2026-12-28)

Aika approved the plan. Until now the rate was typed by hand (525 in the config, 456.73 official for 28.12.2026) and
the default US fee was 0.005 USD per share, far below her broker's public price. Both feed the size of every BUY.

**1. Rate.** With `signalbot.fx.source=nbk` the USD and EUR rates come from the National Bank of Kazakhstan
(`rss/rates_all.xml`, no key) at startup, in the morning and at 18:00 Almaty, and are saved in `fx_rates` (V10). The
default stays `fixed`. That feed states a day with every rate; the other one (`get_rates.cfm?fdate=…`) is asked for a
day and shows one date for the page, which may be the asked one, so an old rate could look fresh. A rate for a day
after today (Almaty) is ignored until the morning read of that day.

**2. An old rate blocks only new BUYs.** Older than 5 calendar days by its own date = stale: sizing a BUY is REJECTED
with the date, and a BUY already waiting for confirmation is not filled either. Exits, SELLs and their bookings always
use the last good rate. No rate ever (empty table and failed read) = no verdicts (D-001); the constants never step in.
The bank is then asked every 5 minutes. If positions are held at such a first start, the service refuses to start: their
stops could not sell without a rate. Once a rate was read, this cannot happen again.

**3. Every trade stores its rate** (`fx_rate`, `fx_date`, `fx_source`); notional, fee, realized gain and tax of one
booking use that one rate. How realized P&L and tax are computed did not change, and that has a limit worth knowing:
**realized P&L converts both the purchase and the sale at the SELL's rate**, so what the held amount gained or lost
because the tenge moved is not in realized P&L, tax or R; it shows only in the total value. For the result in R, the 1R and the fees of the BUYs are converted to the SELL's rate
too. Buy and sell at 100 USD while
the rate goes from 450 to 500: realized P&L is 0, yet cash is up 50 KZT per dollar held.

**4. Fee.** The broker's public tariff without a subscription is 1.00 USD per order + 0.15 USD per share. It is set in
the environment, `FEE_PER_SHARE_USD=0.15` (`.env.example` has it); the built-in default stays 0.005, because existing
integration tests pin their numbers to it and are not edited. `FeeModel` did not change. BUY sizing already subtracts the round-trip fees from 1R, so sizes shrink a
little; that is the intended effect of an honest fee, not a strategy change. The backtest reads the same setting, so
runs with 0.15 are dearer than old ones and not comparable with them.

**Not taken:** falling back to the constants or a second source when NBK is down (two silently different rates);
splitting realized P&L into price and currency parts (a separate decision). **Undo:** `FX_SOURCE=fixed` and
`FEE_PER_SHARE_USD=0.005` in the environment; the table and columns can stay.

---

## D-015 — News calls Claude only while the US market is open; a HOLD is not pushed (2026-12-28)

Aika: "Call Claude on news only while the US market is open. No messages for HOLD."

- `NewsPoller` asks the market clock first. Closed: no feed call, no trigger, and the `since` mark moves on, so
  overnight news does not fire at the open. Claude still sees headlines of the last 24 hours in the context of the first
  trigger of the day; after a weekend the older ones are missing. Clock failing or absent: nothing is polled and the
  mark stays (closed is the safe guess for a paid call; exits do not depend on it).
- Only news is limited. The daily earnings check (T3) still runs at its own hour, at most once a day per symbol, and
  price moves (T1) come only with trades.
- `signalbot.telegram.hold-messages: false`: a HOLD verdict is written to the log and the `decisions` table, not to
  Telegram. Rejections, failures and exits are pushed as before.

**Undo:** drop the clock from `NewsPoller`; set `hold-messages: true`.

---

## D-014 — A hard cap on what Claude may cost (2026-12-28)

Aika: at most 1 USD per day for signals, a separate 1 USD for each weekly scan; when a cap is reached, tell her in
Telegram and stop calling Claude; stops and targets keep working.

**Decision.** `ClaudeClient` is the only place that calls Claude, and every attempt (a retry too) first goes through
`ClaudeBudget`:
- **Reserve before the call.** Under a row lock in PostgreSQL the worst case of the call (prompt bytes + 1,000 tokens
  as input, `max-tokens` as output) is added to everything spent or reserved for the budget. Over the limit → no HTTP
  call. The spend cannot pass the cap with parallel callers, after a crash or with an unreadable database.
- **Settle after it** with the answer's real token usage. A 4xx or 529 frees the reservation; a timeout, a broken
  connection or another 5xx keeps it, because the call may have been billed.
- **A budget day is a New York calendar date**, so one US session is one budget. A scan's budget is its own key.
- **0.30 of the daily 1.00 is kept for held symbols.** Other symbols and the nightly review stop at 0.70.
- **Closed means closed.** A reached limit stays closed until the next day (or until the cap is raised), and one
  Telegram message says so. Later triggers are only an INFO log line, not "NO VERDICT". Calls still in flight reserve
  far more than they cost, so when only they are in the way the day does not close: that one trigger fails as
  "NO VERDICT".
- The Anthropic SDK's own retries are off. `max-tokens` is 4000, because the thinking counts there too; an answer cut
  off or declined is a named failure, paid for and not asked again.
- **Dry run** counts each call it would have made (`DRY_RUN` rows in `claude_calls`) with an estimate: 3 characters
  per token and 1,200 output tokens.

**Why.** A check after the call can only report an overspend. Reserving the worst case first makes the cap true by
construction; the price is that the last few cents of a day usually stay unspent.

**Consequences.** Exits never touch Claude, so a spent budget does not affect them. Prices are configuration: an
enabled model without a price stops the start, and a price change at Anthropic must be copied by hand. The cap covers
this service only, not other users of the same API key. **Undo:** raise `CLAUDE_SIGNALS_PER_DAY_USD` /
`CLAUDE_SCAN_USD`; to remove the cap, drop `ClaudeBudget` from `ClaudeClient` (the V9 tables may stay).

---

## D-013 — An unconfirmed stop or trailing exit never expires in MANUAL (2026-12-28)

Aika: "If a stop or target exit is not confirmed, repeat the alert and never let it expire silently."

**Before.** An exit that fires deletes its guard and submits a PENDING SELL. In MANUAL that SELL became EXPIRED after
`execution.timeout` (30 min) with only a log line, and the shares stayed without a stop.

**Decision.**
- In MANUAL a PENDING `EXIT` of shares still held never expires. It is prompted again, with the same buttons, the
  waiting time and the current price, every `signalbot.execution.exit-reminder` (10 min) while the US market is open;
  outside US hours the reminder waits for the open. A missing or failing market clock counts as open.
- It expires as before only when the shares are no longer held. VERDICT BUYs and SELLs still expire at the timeout.
- A fired exit whose SELL could not be submitted (portfolio or database down at that moment) is retried on every guard
  tick, and the operator is alerted again every 10 minutes while it fails. The exit is
  written to `fired_exits` (V8) before its guard is deleted and removed once its SELL is submitted, so a restart in
  between goes on with it. Until then a BUY of the same symbol is refused, as it is while an exit is PENDING: its fill
  would arm the BUY's own, lower stop and the fired exit would be dropped.
- An exit that could not be booked (a database error during the fill) stays PENDING while the shares are held, in
  MANUAL and in AUTO, instead of becoming FAILED: AUTO tries again at the next sweep, and the operator is reminded.
- The stop check by request, the retry of a fired exit and the sweep run on threads of their own
  (`SchedulingConfig`), so a slow Claude or news call never delays them.
- **Skipped** stays the operator's explicit way to keep the shares without a stop.

Exits never call Claude, so no Claude budget can stop them. **Undo:** remove the
`heldOrUnknown` branch in `ExecutionService.sweep` and `retryUnsubmitted` in `ExitGuardHandler`.

---

## D-011 — Autonomous paper trading is one switch; real orders stay absent (2026-11-30)

Aika (relayed by the strategy session): she wants, eventually, an autonomous trader — it monitors the market,
decides and trades on its own, and she only enters an OTP for a real order. The agreed **first step** is an
autonomous engine that runs the full loop on the **paper** wallet non-stop, with an honest R journal, keeping real
broker orders OFF, so weeks of paper results show whether there is any edge before real money is at risk. Her own
research says intraday direction is close to a coin flip, so the journal's job is to reveal honestly whether the
strategy beats commissions.

**The loop already exists in pieces.** Triggers (T1 price move, T2 news, T3 earnings) → `SignalDispatcher` →
`LiveDecisionHandler` (Claude verdict, then code-side earnings blackout → ATR → stop → size → risk limits) →
`ExecutionService`; in `ExecutionMode.AUTO` the `ExecutionSweeper` auto-fills the pending execution on the paper
wallet after `auto-fill-delay`, and the SELL's result in R is journaled (`paper_trade.result_r`, `RMultiple`,
`Expectancy`, the nightly review's "Trades in R"). So autonomy was already reachable — but only as an *emergent*
combination of three unrelated flags (`trigger.dry-run=false`, `claude.enabled=true`, `execution.mode=AUTO`), with
nothing to keep them coherent. A half-on state (triggers firing while executions sit in MANUAL, or Claude disabled)
would silently stop trading for an unattended run and no one would notice.

**Decision.** Add `signalbot.autonomous.enabled` as the one authoritative switch (default off) and
`io.github.signalbot.autonomous.AutonomousMode`:
- when on, **startup fails** unless the three sub-flags agree (`claude.enabled=true`, `trigger.dry-run=false`,
  `execution.mode=AUTO`), with a message naming exactly what to set — fail fast, never half-on;
- it logs the posture loudly at startup (a banner stating the loop and that **real broker orders are OFF**) and runs
  a liveness heartbeat (`track-record-cron`, default every 6 h, Almaty) that logs the running R track record, reusing
  `ExpectancySection` so the R format lives in one place;
- it changes **no** strategy parameter (D-005 holds) and adds **no** execution path — it only validates and announces
  the existing one.

**The broker seam stays closed on purpose.** The one place a future real-broker adapter could attach is the
`ExecutionService` fill chokepoint together with `ExecutionMode`. This step deliberately does **not** add an
order-placing port, method, adapter or even a stub, and does not add a `LIVE` mode: README/CLAUDE.md forbid it and
`NoOrderPortTest` enforces it at build time. "Seam present but unimplemented/disabled" here means the chokepoint is
identified and documented, not that any broker code exists. Turning on real orders is a separate, explicit future
decision with Aika, not a config flag.

**Why.** One switch that refuses to run half-configured is safer for a weeks-long unattended run than three flags a
person must line up by hand; a loud posture log makes "no broker, paper only" visible every start; the heartbeat
proves the process is still alive and keeps the honest R record in view.

**Consequences.** Default behaviour is unchanged (switch off → MANUAL confirmation as before). With the switch on and
the sub-flags set, the service trades the paper wallet unattended and the journal in R accumulates. **Not taken:**
forcing the sub-flags from the switch (silently mutating other beans' config hides what is on); a `LIVE`
`ExecutionMode` that throws (an order path the owner's hard rule forbids, even disabled); a second R formatter for
the heartbeat (would duplicate `ExpectancySection`). **Undo:** delete the `autonomous` package and
`AutonomousProperties`, and the `signalbot.autonomous` block; nothing else depends on them.

---

## D-010 — Backtest on history, and a market universe instead of hand-written lists (2026-11-27)

Aika (relayed by the strategy session): «давай сделаем проверку на истории для бота. давай уберем захаркоженный
список», «хочется чтобы смотрел на весь рынок а не на список бумаг которые заранее выбрали». Forks were decided
without her by the option easiest to undo (her rule: nothing waits); each says how to undo it. Tasks BT-001…BT-036;
the lab tasks they replace are marked `dropped` in the queue. No real orders, ever (README) is unchanged; the
backtest never calls a broker.

**Relation to D-005.** This is the first instrument for D-005, not all of it: D-005 also asks for walk-forward and
delisted tickers, which this version lacks (train/test split only; today's companies only). So **no starting value
changes on its results**; it measures entry rules under the fixed starting values. Making k, risk or activation
parameters of a run is a later decision.

**1. Entry is a rule in code; the model is not part of the backtest.** An entry rule is a pure interface: history up
to and including day D → ranked candidates. Claude's verdict cannot be reproduced, so it is no entry rule here; in the
live path it stays a filter that can only lower risk (D-009).

**2. The engine calls the production rules, never copies them.** `Atr` over the same window as live (30 bars, the
constant moves to `application`), `StopPolicy` (D-002, D-007), the whole BUY sizing of the live path (concentration
cap, cash cap, round-trip fee estimate, then `PositionSizer`; moved from `LiveDecisionHandler` to `application`),
`ExitGuard` with `TrailingPolicy` (D-004), `RiskLimitEvaluator` (open positions, trades per day, daily loss stop),
`EarningsBlackout` (D-006, only when earnings history is given; the report says when not), `RMultiple` for R, fees
through `FeeModel` via a fee function. "Top N of a rule on a day" is one class used by the backtest, the screener and
the live watchlist. A rule that lives in an adapter moves to `application` first.

**3. No look-ahead, conservative fills.** Decide on the close of D, enter at the open of D+1; every input uses bars up
to D only. Slippage **10 bps per side** (starting value) on entries and on every exit. Each later bar is fed to
`ExitGuard` as open, low, high, close: what fires at the open fills at the open (a gap below the stop fills at the
open, not the stop); inside the bar the low comes before the high, so when the stop and a trailing exit could both
happen inside one bar the stop (the worse) counts; a stop inside the bar fills at the stop level, a trailing exit at
its level. On the entry bar only the stop is checked (low), never trailing. No time exit (live has none). A test
replaces every bar after D and checks that nothing decided up to D changes.

**4. Prices: split-adjusted for the rules, raw for levels and shares.** ATR, ATR%, returns, averages, stops, the
exit guard and R use split-adjusted bars (D-008). Anything that depends on the *level* of the day — `close ≥ 5 USD`,
the screener's `price ≤ max`, volume in shares (ADV), the number of shares bought and the per-share fee — uses the
raw (unadjusted) series of that day; the store keeps both, and a scale (raw ÷ adjusted close of the day) converts
between them. Otherwise a later split would leak into past filters.

**5. Universe instead of lists.** A port answers "which symbols could be traded on day D". First implementation: the
symbols of Alpaca's active, tradable `us_equity` list (ETFs included, as Alpaca lists them; OTC excluded) that have a
bar on D in the local store, filtered by **raw close ≥ 5 USD** and **average dollar volume of the 20 sessions before
D ≥ 20 million USD** (starting values). Today's list holds today's companies only: **every report says delisted
companies are missing and results are biased upwards.** `screen.candidates` goes; the screener ranks the universe
with R3. The live watchlist becomes **held, then armed, then the top of a rule** (`signalbot.watchlist.rule`, default
R3) up to **5 symbols in total by default — the size of today's list**, because every symbol costs Claude calls
(paid API); held and armed are never cut; the free IEX stream allows up to 30, and raising the total is Aika's
decision. It is computed once a day. `signalbot.watchlist.symbols` stays as an explicit
override (empty by default). A missing or stale store (last day older than 5 trading days) gives held ∪ armed only
(exits keep working, no new entries) and an operator alert (D-001). The stream re-subscribes once a day (close, then subscribe —
the free plan allows one connection; on failure the old list again, else snapshots keep the exits).

**6. History on disk, loaded by Aika.** One CSV per symbol (split-adjusted) and one `.raw.csv` (raw) under
`${SIGNALBOT_DATA_DIR:-~/.signal-bot/history}`, outside the repository; SPY also as a total-return series
(`adjustment=all`) for the benchmark only. History starts 2015-01-01 so that 100-session rules are ready when
training starts. The loader re-fetches a symbol whole when a new split changes the overlapping bar. A bar that `DailyBar` refuses skips that symbol (listed in the load summary), it never enters the
store. The loader needs Alpaca keys, which the cloud never has: agents build and test on fixtures and synthetic
series; Aika runs `./gradlew screen --args='history-load'` and `…='backtest --rule R1'` (the `screen` entry point;
build files are hers; memory via `JAVA_TOOL_OPTIONS=-Xmx8g`).

**7. First rules to measure (hypotheses, not advice).** Parameters are starting values (D-005):
- **R0** random entry among the universe with a fixed seed — the control: what exits and risk alone give.
- **R1** momentum: close above the highest high of the previous 20 sessions, ranked by the 60-session return.
- **R2** pullback in trend: close above its 100-session simple average and three lower closes in a row, ranked by the
  distance below the 5-session high.
- **R3** the screener's PASS rule (raw price ≤ max, ADV ≥ 5 M shares and ATR% in [2, 4] over the screener's 60
  bars), moved to `application` so the screener and the backtest share it.
- **R4** insider purchases: ≥ 3 different owners buying in the open market within 10 days (SB-406), known on the
  **filing date**. The EDGAR client takes its User-Agent only from `SIGNALBOT_EDGAR_USER_AGENT` (no name or address
  in code or the repository).

**8. The report and the status, fixed before the first run.** One command, deterministic. Starting equity = the
paper wallet's seed converted at the configured FX rate (the account the live path sizes against), `--equity`
overrides it. Default split: train 2016-01-01…2021-12-31, test 2022-01-01…2025-12-31. The report shows trades, win
rate, average win and loss in R, E in R with a 95 % bootstrap interval (fixed seed), maximum drawdown in R, fees as a
share of the gross result, and the same for R0 (median of 20 seeds) and for buy-and-hold SPY (total return). Status,
from the **test** period:
- **VERIFIED** — at least 30 trades, the lower bound of E's interval > 0, the train |t| of the mean R at least the
  Bonferroni bar for the variants logged for this rule (SB-506), and E > R0's median E;
- **CANDIDATE** — the train bar is met and test E > 0, but the interval includes 0 or there are fewer than 30 trades;
- **NOISE** — anything else.
A **variant** is a distinct set of rule parameters, period, split, max price and equity (R0's seed is not); the
current run counts. Every run appends a line to `docs/backtest/runs.md` at the repository root; Aika commits it.

**Not taken.** A Gradle module or task (build files); Claude in the backtest; intraday bars; dividend adjustment for
the rules (D-008); walk-forward in the first version (`TimeSplits` allows it later); a 30-symbol live watchlist
(cost); excluding ETFs (Alpaca's list has no reliable flag).

---

## D-009 — The model can only lower risk; text from outside is data (2026-11-27)

Agreed with Aika while reading the code (relayed by the strategy session). **Undo:** revert SB-043.

The model's answer may only make a trade smaller or not happen: it can say HOLD, give a smaller quantity than code
allows, or a stop that code accepts within the D-002 band. Code alone decides the size (D-003), the stop band (D-002),
the limits and the blackout (D-006); nothing the model writes raises them. Text from outside the system — news
headlines and sources, later filings — enters the prompt only as marked, cleaned, length-bounded data, with the
system prompt saying it is never an instruction (SB-043). No real orders, ever (README) is unchanged.

---

## D-008 — Daily bars are split-adjusted (2026-11-27)

Agreed with Aika while reading the code (relayed by the strategy session). **Undo:** drop the parameter in
`AlpacaBarsQuery` (SB-041).

**Context.** Alpaca's historical bars default to `adjustment=raw` (docs.alpaca.markets, "Historical bars", checked
2026-11-27 by the strategy session). On a split day the true range becomes the whole price gap, so ATR(14) is
inflated for about two weeks and the stop and size (D-002, D-003) are wrong.

**Decision.** Daily bars are requested with `adjustment=split`. Not `all`: the dividend adjustment shifts past prices
away from the levels that really traded, and the stop is placed against real prices. `feed=sip` (Alpaca's default)
is passed explicitly, so a change of plan cannot silently switch volume and prices to IEX only. The reference page
(docs.alpaca.markets/reference/stockbars, read 2026-11-27) gives `feed` default `sip` and says the default `end` is
"the current time if the user has a real-time access for the feed, otherwise 15 minutes before the current time" —
so the request sends no `end`, and a plan without real-time SIP still gets completed daily bars. Not checked live (no
keys in the cloud): if the first live run gets 403 on bars, that is the place to look.

---

## D-007 — No BUY with a stop at or below zero (2026-11-27, decided without Aika)

**Decided without Aika** (her instruction: nothing waits for her). **Undo:** remove the two guards in
`StopPolicy.forBuy` (task SB-031).

**Context.** Issue #16: on a cheap or very volatile instrument `entry − 2 × ATR` is ≤ 0, and `StopPolicy` returned it
as a valid stop; sizing and the Telegram prompt would show it as a real stop with a meaningless 1R.

**Decision.** A Claude stop ≤ 0 is unusable and replaced by the ATR stop (as D-002 replaces any unusable stop). If the
ATR stop is ≤ 0 too, there is no usable stop: the BUY is **REJECTED** "no usable stop" (D-002: never a BUY without a
stop).

**Not taken.** Clamping the stop to a tiny positive price (a fake, huge 1R); a wider band (a starting value, D-005).

---

## D-006 — No new BUY just before the company's earnings (2026-11-26, decided without Aika)

**Decided without Aika** (her instruction of 2026-11-26: "nothing should wait for me"; the queue author chose the
option easiest to undo). **Undo:** set `signalbot.risk.earnings-blackout-trading-days: 0` (off), or revert the
tasks SB-018…SB-020.

**Context.** The November requirements ask for no entry, or a smaller size, before FOMC/NBK decisions, CPI and the
company's earnings. Only the company's earnings have a source in the code (`EarningsCalendar`, Finnhub); there is no
macro calendar.

**Decision.** A BUY is **REJECTED** ("earnings on <date>, within N trading days") when the symbol reports earnings
within **N = 2 trading days** (starting value, D-005), counted by the same trading-day rule the earnings trigger uses
(moved to `application`, one rule in one place). Earnings **today** block too. N = 0 switches the blackout off (an
explicit guard, independent of the trading-day rule). "Today" is the date in `America/New_York` (earnings dates are
US exchange dates), read from an injected `Clock`. A configured calendar that fails → REJECTED (D-001, as with no
ATR); no calendar bean → no blackout, logged. SELLs and protective exits are never blocked.

**Not taken.** Reducing the size instead of rejecting (needs a second sizing rule); macro events (no data source —
after the vacation); doing nothing until Aika is back.

---

## D-004 — Trailing take-profit (2026-11-14)

**Context.** `Verdict.takeProfit` was a fixed level fired once by `ExitGuard`.
In the terminal used for manual execution (QUIK), "take-profit" is a
*trailing* order: reaching the TP price only starts tracking; the order fires
when price pulls back from the best price by an *offset*, and the limit price is
placed a *protective spread* beyond the breakout so it actually fills. The
owner chose trailing.

**Decision.** A BUY's take-profit is a trailing exit with three parameters,
computed by code from the trade's R (D-003) and ATR (D-002):

| Parameter | Meaning | Starting value |
|---|---|---|
| activation | price at which trailing starts | `entry + 2R` |
| offset | pullback from the best price that fires the exit | `1 × ATR(14)` |
| protective spread | limit price = breakout price − spread (shown to the operator) | `0.1 × ATR(14)` |

- Tracking uses the **last trade price** (the same rule the terminal uses), not
  bid/ask. Before activation the best price is not tracked.
- After activation: `best = max(best, price)`; exit when `price < best − offset`.
  The exit is a SELL execution (`ExecutionSource.EXIT`) with
  `refPrice = breakout price` and suggested limit `breakout − spread`.
- **The stop stays armed after activation.** In the terminal's combined
  "take-profit + stop-limit" order the stop is no longer checked once TP
  activates. We keep it as a floor; with the starting values the trailing exit
  (≥ `entry + 2R − 1 ATR` = `entry + 1.5R`) always sits above the stop, so the
  only difference is a gap through both, where keeping the stop is the safer
  simulation.
- Claude's `takeProfit` is logged for review but not used.
- Best price and activation state are persisted (`position_guards`) so a
  restart does not reset trailing.

**Why.** Matches how the order would really be placed, so paper P&L is not
better than the real one. Activation at 2R keeps winners ≥ 1.5R, which is what
makes expectancy positive at a modest hit rate (`E = P(win)·avgWin − P(loss)·avgLoss`).
No source gives numeric offset/spread values; ATR-based values scale with the
instrument's normal swing, the same reasoning as the ATR stop.

**Consequences.** `ExitGuard` gains per-symbol trailing state; `ExitType`
gains `EXIT_TRAIL`; V7 migration adds trailing columns. Fixed-level TP is
removed.

---

## D-003 — Position size is computed by code from the stop (2026-11-14)

**Context.** Claude returned `quantity` directly; risk limits were only counts
and portfolio percentages. Risk per trade in R was not enforced.

**Decision.** For a BUY:

```
riskBudgetKzt = totalValueKzt × riskPerTradePct          (starting value 1%, hard cap 2%)
riskPerShare  = (entry − stop) in instrument currency → KZT via FX
qty           = floor( (riskBudgetKzt − estRoundTripFeesKzt) / riskPerShareKzt )
qty           = min(qty, claudeQty, concentrationCapQty, cashQty)
qty < 1       → REJECTED ("risk budget too small for this stop distance")
```

- **Claude may only lower the size.** Its `quantity` is an upper bound; code
  never increases it. A higher Claude quantity is logged.
- Concentration (30% of total) and available cash now **cap** the size instead
  of rejecting the verdict outright; rejection remains only when the capped
  size is below one share.
- Whole shares only (conservative; matches exchanges without fractional lots).
- Estimated round-trip fees come from the existing `FeeModel` and are counted
  inside the 1R budget.
- `1R` (KZT) and `riskPerShare` are stored on the execution; realised result
  of each closed trade is stored in R (input for the nightly review's
  expectancy).
- SELL: size = Claude quantity capped at the held quantity (no stop needed).

**Why.** "Size from risk, not from desire": `qty = capital × risk% / (entry − stop)`,
1% (max 2%) of capital per trade. With a volatility stop the risk in R is the
same on calm and nervous instruments; only the share count changes.

**Consequences.** `RiskLimits` gains `riskPerTradePct` (+ hard cap);
a pure `PositionSizer` in `application`; `RiskLimitEvaluator` keeps the
daily-loss, trades-per-day, holding-period and open-positions checks.

---

## D-002 — BUY without a usable stop gets an ATR stop, shown to the operator (2026-11-14)

**Context.** `Verdict.stop` was optional; a BUY without a stop could be
executed with no defined exit, i.e. undefined risk.

**Decision.**

- `ATR(14)`, Wilder's smoothing, on daily bars; `stop = entry − k × ATR`,
  **k = 2** (starting value; practice uses 1.5–3).
- Claude's stop is **accepted** if its distance is within `[1.5, 3] × ATR`.
  If it is missing, or tighter than 1.5 ATR (inside normal noise), or wider
  than 3 ATR (risk too diluted), the ATR stop **replaces** it.
- The Telegram execution prompt always shows the stop, its source
  (`CLAUDE` / `ATR`) and, when replaced, Claude's original value. The operator
  cancels by pressing **Skipped**: a BUY is never executed without a stop, so
  "cancel the stop" means "do not take the trade".
- No ATR available (no bars, feed error) → the BUY is **REJECTED** with that
  reason (no silent fallback, consistent with D-001).
- The stop is never moved down after entry. Moving it widens 1R.

**Why.** The exit is defined before the entry and never moved. ATR puts the stop
outside the instrument's normal daily swing, so ordinary noise does not knock
it out, and makes size (D-003) comparable across instruments. Silent rejection
would hide useful signals; silent substitution would hide a changed trade, so
the substitution is visible and cancellable.

**Known limits** (shown in docs, not hidden):
- A stop is not a guaranteed exit. It fires on the trade price, lives on the
  broker's server, and a gap can skip it. Paper exits are filled at the
  operator's (or last) price, not at the stop, so realised loss can exceed 1R;
  that is recorded, not clipped.

**Consequences.** New port for daily bars (`PriceHistory`); ATR moves from the
`screen` CLI into `application` and is shared (the screener switches from a
simple mean to Wilder's ATR — a small change in its ATR% column).

---

## D-001 — Errors are not data (2026-11-14, commit c812e4b)

A failed or malformed source throws `SourceFailureException`; an unusable
Claude response throws `DecisionFailedException` and is logged with
`action=ERROR`. No verdict is built on top of either; the operator gets a
Telegram alert. An empty result means only "the source answered: nothing".
Fills are idempotent: one transaction, conditional `PENDING` updates, and a
unique `paper_trade.execution_id`.

---

## D-005 — Parameters are not tuned by hand (pending)

Every **starting value** above (k = 2, risk 1%, activation 2R, offset 1 ATR,
spread 0.1 ATR, earnings blackout 2 trading days — D-006) is an assumption. Changing them is a backtest decision:
walk-forward, delisted tickers included, no look-ahead, and the number of
variants tried recorded. Until then they stay fixed.

---

## Cloud run setup (2026-11-25)

Infrastructure choices made while preparing the cloud week; none changes how a verdict becomes a trade.

- **`backlog.py` is a copy of learning-exchange's**, with its test file unchanged except the queue-size floor
  (40 → 20). signal-bot adds rows to `PROTECTED` / `APPEND_ONLY` / `INTAKE_DENY` (build files,
  `adapter-broker-private/**`, Flyway migrations, `.gitignore`, `docker-compose.yml`, `portfolio.yml`) and the task
  field `rewrites` (tests in `test_backlog_signalbot.py`). A shared library for both repositories comes later;
  until then a fix in one copy is ported to the other by hand. Synced with learning-exchange `main` after its
  PR #55 (tech-debt register, write-only experience log, `prod-changes`) on 2026-11-25; signal-bot additionally
  counts Flyway migrations as production for the reviewer's "tests in a vacuum" check.
- **`rewrites`**: steps of the ATR plan change behaviour that existing tests pin (simple-mean ATR in the screener,
  concentration rejection, fixed take-profit). Such a task names the one test file it may edit; anything else in
  `src/test` stays append-only, and intake never copies the field.
- **Testcontainers 1.21.4** (test scope; Boot 3.4.2 brings 1.20.4, which Docker 29 refuses). The two integration
  tests skip without Docker (`disabledWithoutDocker`), so a cloud session without Docker can run the build; CI
  checks Docker first and fails if any test was skipped.
- **The worker no longer scans `io.github.signalbot.screen`.** The first CI run with Docker showed the integration
  tests could never start: `ScreenApplication` (the `screen` CLI's own `@SpringBootApplication`, excluding the
  datasource and Flyway) was picked up by the worker's component scan, Boot merged its excludes, and the worker
  lost its `JdbcClient`; `ScreenRunner` would also have run the screener at worker startup. The CLI keeps its own
  entry point (`./gradlew screen`).

- **Intake without a daily cap (2026-11-26, Aika: "лучше пусть останется не доделанным чем закончатся").** signal-bot's
  `backlog.py intake` moves every proposal that passes the filter (learning-exchange keeps its cap of 5 — the one
  deliberate difference between the copies besides the rows above), runs every three hours, and logs only lines the
  intake log does not hold yet, so a repeated run commits nothing. `test_backlog.py`'s cap test now expects all seven
  good proposals; `test_backlog_intake_signalbot.py` covers the rest.

## Questions of 2026-11-26, decided without Aika

Aika's instruction (2026-11-26): nothing waits for her. Each question of the queue author got the recommended option,
or else the one easiest to undo. Things only Aika can do (money, keys, accounts, repository settings, build files,
live calls) are listed in `docs/backlog/QUESTIONS-BEFORE-LEAVE.md` under "After the vacation", not queued.

- **Event filter** → D-006 (earnings only). Undo: the property to 0.
- **Insider buys in the Claude prompt** → not added; the line (SB-411) stays in the lab until H-001 is measured. Not
  taken: adding it now (a verdict input nobody measured). Undo: one `append` in `ClaudePromptBuilder`.
- **Lab label rule** (SB-515: < 30 trades → candidate; Bonferroni bar on |t|; holdout must agree) → kept as written,
  constants marked "lab starting rule". Not taken: no multiple-testing correction (overstates edges). Undo: the
  constants in `LabelRule`.
- **Debounce key** → stays the symbol only (pinned by SB-229). Not taken: symbol + trigger type (more Claude calls
  per symbol). Undo: the key in `SignalDispatcher.dispatch`.
- **Lab as a Gradle module, PIT plugin** → not now: both need build files, which agents may not change. The lab stays
  in `application/lab`; mutation testing stays by hand (SB-701…SB-717).

## Tech debt becomes tasks by itself (2026-11-27, ported from learning-exchange PR #112)

- `backlog.py intake` also reads every `docs/backlog/tech-debt/*.md` and every open `tech-debt` issue by the owner or
  collaborators, all in the proposal format (`docs/backlog/TECH-DEBT.md`); `kind: bug` → `priority: bug`, which
  `next_task` picks before any other ready task; an issue is closed once all its proposals are tasks (re-checked on
  every run). Intake runs after every automerge sweep that merged, on `tech-debt` issue events, and every 3 hours.
  signal-bot keeps its differences: no daily cap, log dedupe, `replaces`.
- `gradle.properties`: Gradle retries a Maven Central 429 eight times from 3 s (issue #18), instead of 3 times.

## Tech-debt bugs of 2026-11-27, decided without Aika

Aika's instruction: nothing waits for her. The queue author turned the behaviour bugs of the tech-debt register
into tasks SB-031…SB-040 at the front of the queue and chose where a choice was needed:

- **#16, stop ≤ 0 (SB-031)** → D-007.
- **#28, #30, races (SB-032, SB-033)** → `ExitGuard`'s mutating methods share one monitor; a trailing-state write
  only matches a guard row with the same levels. No behaviour choice; undo = revert. SB-033 may edit
  `TrailingRestartTest` (`rewrites`): only its in-memory store fake gains the override of the new conditional
  `saveTrailingState`, so the fake keeps recording writes; no assertion changes.
- **#31, re-fire after restart (SB-034)** → test first; the code deletes the guard row when an exit fires, so it may
  not reproduce. Found with it: a Skipped or expired exit SELL leaves the position with no stop → **SB-035 lists such
  positions in the nightly review**. Not taken: re-arming the stop (the price is usually already below it, so it
  would fire and prompt again in a loop); re-arming the trailing take-profit (its best price is gone). Undo: the
  line in `NightlyReviewJob`.
- **#24, unused SYMBOL_CONCENTRATION (SB-958)** → deprecated, not deleted. Undo: remove the annotation.
- **#40/#42, 14-day horizon (SB-954)** → values above the horizon are refused at startup. Not taken: widening the
  horizon. Undo: remove the check.
- **#18, first Gradle run fails (Maven 429)** → not queued here; the coordinator's common fix comes separately.

## Backlog run (December 2026)

Decisions the cloud agents took without Aika, one bullet each (task id, question, choice, options not taken).

- **SB-002** — How does the Alpaca adapter leave out the still-open session (the `PriceHistory` contract)? Choice:
  ask for the newest `count + 1` daily bars (`sort=desc`, `start` = today − (2·count + 10) calendar days, because
  without `start` Alpaca returns only the current day) and drop any bar dated today or later in `America/New_York`;
  so today's bar is left out even after the close. Also: `o` and `v` are as strict as `h`/`l`/`c`/`t`, and a bar
  `DailyBar` rejects (e.g. `h < l`) is a `SourceFailureException`. Not taken: an `end` query parameter (behaviour at
  the day boundary harder to test without a live call); keeping today's bar after 16:00 (needs the market clock).
- **SB-005** — What does `StopPolicy` do with an ATR of zero or below (flat bars give ATR 0, and `entry − 2 × 0`
  would be a stop at the entry, i.e. undefined risk)? Choice: treat it like no ATR — `Optional.empty()`, so the
  caller rejects the BUY with "no ATR" (D-002: no silent fallback). Also: `forBuy` is static on a final class, like
  `Atr`, and the ATR stop is not rounded (scale follows the inputs). Not taken: throwing (a data condition, not a
  programming error, would stop the pipeline); accepting a zero-distance stop.
- **SB-006** — Details of `PositionSizer` that D-003 leaves open. Choices: (1) on a tie the earlier bound in the
  order RISK, CLAUDE, CONCENTRATION, CASH is reported, so a Claude quantity equal to the risk size is not `CLAUDE`;
  (2) no Claude quantity (`OptionalLong.empty()`) means no Claude bound; (3) `riskKzt` = final quantity ×
  `riskPerShareKzt` (the 1R actually taken, fees not included), not the budget; (4) `entry ≤ stop` throws
  `IllegalArgumentException` instead of a rejection (`StopPolicy` never yields it, so it is a caller bug);
  (5) `RiskLimits` also refuses a `riskPerTradeCapPct` above 0.02 (D-003's hard cap) or ≤ 0, and a
  `riskPerTradePct` ≤ 0; (6) a rejection names the bound that made the size < 1 (e.g. "available cash buys less
  than one share"). Not taken: storing the budget as `riskKzt` (realised R would then be measured against risk not
  taken); a rejection instead of an exception for `entry ≤ stop` (would hide a bug upstream).
- **SB-010** — How does the Telegram prompt get the sizing facts, and how are they shown? Choice: the gateway reads
  the execution row by id (`ExecutionStore.find`), so `ExecutionGateway` and its callers stay unchanged; if the row
  cannot be read the prompt still goes out without the sizing lines (logged), because a missing prompt would block
  the operator more than a shorter one. Sizing lines only for a BUY with sizing facts. Prices show at least two
  decimals and never lose digits (an unrounded ATR stop shows in full); 1R is rounded HALF_UP to whole tenge with a
  space as thousands separator; an ATR stop without a Claude stop reads `Claude: none`. Not taken: a
  `promptExecution` overload with `SizingInfo` (a default method would break the existing Mockito verifications
  of the five-argument call); rounding stops to two decimals (would change the number the operator places).
- **SB-009** — Details of the live BUY path that D-002/D-003 leave open. Choices: (1) the live path prices and sizes
  in USD with US fees (Alpaca is its only feed and the paper wallet defaults to USD/US), as the existing
  `riskContext` already assumed; (2) round-trip fees = 2 × `FeeModel.compute(US, q, q × entry)` where q is the size
  the other bounds allow before fees, then the size is computed again with those fees (fees only lower the size, so
  this never under-counts them); (3) cash qty = floor(Σ over all cash balances of (KZT value − reserved in KZT) /
  entry in KZT), read from the context's `CashReader` balances, buy fee not deducted; (4) a fractional Claude
  quantity is floored, a missing one is no bound; (5) `SizingInfo.riskPerShare` is `entry − stop` in the instrument
  currency (the column sits beside `atr` and `claude_stop`; KZT is in `risk_kzt`); (6) no portfolio value or no
  entry price → REJECTED with that reason, like "no ATR"; (7) the submitted verdict's `entry` is the price the
  size was computed at, so the evaluator's concentration check sees the notional the cap was sized for;
  (8) `RiskLimits` is now a bean (`TriggerConfig.riskLimits`) shared by the evaluator and the sizing. Not taken:
  fees for Claude's quantity (absent for some verdicts); a second fee or FX rule. Undo: `LiveDecisionHandler.size`.
- **SB-011** — Details of the ATR line in the Claude prompt. Choices: (1) `ContextAssembler` uses the live BUY
  path's `LiveDecisionHandler.ATR_BARS` (30) and `ATR_PERIOD` (14), so prompt and gate see the same ATR; (2) the
  ATR shows rounded HALF_UP to 2 decimals and the percent of the last price to 1 decimal; without a snapshot (no
  market-data feed) the line is `ATR(14): <value>` with no percent; (3) "not available" covers no `PriceHistory`
  bean, a failing history (logged WARN, the context does not fail — ATR is context, not a gate), too few bars, and
  an ATR of zero or below (as `StopPolicy` treats it, SB-005); (4) the stop band (1.5–3 ATR, else 2 ATR) is one
  bullet in the system prompt's rules, written as text because `StopPolicy`'s constants are package-private
  (tech debt SB-011-1). Not taken: failing the context on a broken history (would block HOLD/SELL verdicts on a
  number that is only context). Undo: `ContextAssembler.atr` and `ClaudePromptBuilder.atr`.
- **SB-012** — Details of the trailing take-profit in `ExitGuard` that D-004 leaves open. Choices: (1) `ExitSignal`
  gains a nullable `suggestedLimit` (EXIT_TRAIL: breakout price − spread; stop and fixed TP: `null`) and keeps a
  4-argument constructor, so existing callers compile unchanged; (2) `state(symbol)` returns an
  `Optional<TrailingState(best, activated)>`, empty when the symbol has no trailing armed; (3) `best` is `null`
  exactly when not activated — `restore` with an inconsistent pair throws `IllegalArgumentException`, and
  `TrailingLevels` refuses a negative offset or spread; (4) the stop, fixed TP and trailing exit each fire once,
  independently, as the existing levels did (the handler disarms on any exit anyway); `arm` and `armTrailing`
  replace each other and reset the trailing state; (5) the activation tick sets best = price and cannot exit on the
  same tick. Not taken: silently accepting an inconsistent restored state (would hide a persistence bug); a
  separate per-symbol trailing map (two maps could drift apart). Undo: `ExitGuard.onTrailingPrice`.
- **SB-013** — Details of arming and persisting the trailing take-profit that D-004 leaves open. Choices: (1) a BUY
  fill arms trailing only with an ATR above zero, a stop, and a fill above the stop (R > 0); otherwise the stop
  only, logged (an ATR ≤ 0 is "no ATR", as SB-005); (2) `PositionGuardStore.saveTrailing` writes the levels and
  `risk_kzt` and resets `best_price`/`activated` after the unchanged `upsert`, in the same transaction, and with no
  trailing it clears the columns so a re-bought symbol never inherits the old levels; (3) the D-004 factors (2R,
  1 × ATR, 0.1 × ATR) are private constants of `ExecutionService.trailingFor`, unrounded; (4) `GuardLoader` reads
  the new `findAllGuards` (the old `findAll` is left in place) and, for a stored state `TrailingState` rejects
  (activated without a best price, or the reverse), logs an ERROR and arms the stop only instead of failing
  startup, so the other positions stay guarded; (5) `TrailingStateWriter` keeps the last saved state in memory,
  writes only an activated state that differs from it, and on a failed write logs a WARN and retries on the next
  tick; a restored activated state is remembered so the first tick after a restart does not rewrite it. Not taken:
  writing on every tick (the task forbids it); failing startup on an inconsistent row (all guards would be
  unarmed). Undo: `ExecutionService.trailingFor`, `GuardLoader.load`, `TrailingStateWriter.afterPrice`.
- **SB-014** — How the trailing exit's suggested limit reaches the execution and the prompt. Choices: (1) a
  five-argument `ExecutionService.submit(verdict, source, ref, sizing, limitPrice)` overload (a four-argument one
  taking a `BigDecimal` would make `submit(v, s, p, null)` ambiguous) and a ten-argument
  `ExecutionStore.insertPending` writing `limit_price`; the handler uses them only when the signal carries a
  suggested limit, so a stop exit takes exactly the old path; (2) `ExecutionRow` gains `limitPrice` as its last
  component and keeps its 10- and 11-argument constructors; (3) the prompt adds a second line
  `Suggested limit 109.80` (at least two decimals, as the other prices) and the immediate alert ends with
  `, limit <value>`; (4) the limit is not rounded to a tick (the ATR spread is unrounded, as in SB-013). Not taken:
  updating the row after insert (the task forbids it); putting the limit into the first prompt line (would change
  the line existing tests and the operator already read). Undo: `ExitGuardHandler.handle`.
- **SB-016** — Details of "Trades in R" in the nightly review. Choices: (1) a closed trade is every SELL with a
  `result_r` (a partial SELL counts as its own trade, as SB-015 stores R per SELL); SELLs without R are counted
  and shown as `left out (no 1R): n`, as `RMultiple`'s Javadoc promised; (2) `Expectancy` computes E as
  `(Σ wins − Σ |losses|) / n`, the D-004 formula without rounding intermediate values, scale 4 HALF_UP; the review
  shows R values to 2 decimals HALF_UP, the win rate as a whole percent, E with a sign (`+0.38R`); (3) the section
  goes into the summary Claude receives and is appended verbatim after Claude's written review, so the stored and
  pushed review always carries the code's numbers even when Claude omits or restates them; (4) "too few trades to
  judge" below 20 trades in R (`ExpectancySection.MIN_TRADES_TO_JUDGE`). Not taken: relying on Claude to repeat
  the numbers (the task forbids Claude computing them); counting trades without R as 0R (would distort E). Undo:
  `NightlyReviewJob.run` and `ExpectancySection.format`.
- **SB-020** — Details of the live earnings blackout that D-006 leaves open. Choices: (1) the check runs after the
  "no entry price" check and before the ATR step, so a blacked-out BUY never asks for bars; (2) any
  `RuntimeException` from the calendar (not only `SourceFailureException`, e.g. an open circuit breaker) rejects
  the BUY with "earnings calendar unavailable (<message>)" — fail closed, D-001; (3) the window asked for is today …
  today + 14 calendar days, the horizon `TradingDays` already uses; (4) the property lives in a new
  `RiskProperties` record (`signalbot.risk`), and an absent property binds to 0 (off), while `application.yml`
  sets the starting value 2; (5) `Clock` is a `@ConditionalOnMissingBean` bean in `ClockConfig`. Not taken:
  catching only `SourceFailureException` (a breaker exception would then escape `handle` and drop the verdict
  without a notice). Undo: `LiveDecisionHandler.earningsBlackout`.
- **SB-033** — What does the trailing writer do when the conditional write updates 0 rows, and how are the levels
  compared? Choice: log at INFO and remember the state as handled, so the same stale state is not retried on every
  tick (the next new best or activation tries again); the store compares the levels at the columns' scale
  (`CAST(:x AS NUMERIC(20, 6))`), so in-memory levels with more decimals than V7 stores still match their own row.
  Not taken: retrying on every tick (an INFO line and an UPDATE per tick for a write that cannot succeed); comparing
  the raw values (an ATR with more than 6 decimals would never match and no state would ever be saved).
- **SB-039** — Details of splitting long Telegram messages. Choices: (1) the limit 4 096 is counted in Java `char`s
  (UTF-16 code units), and a hard cut never separates a surrogate pair (it moves one char earlier); (2) a line break
  "within the last 500 characters" means a `\n` at index limit − 500 … limit − 1 of the part; the `\n` stays at the
  end of the part it closes, so the parts joined are exactly the original; (3) the nightly review splits the whole
  pushed text (`Daily review\n` + review), so the header is only on part 1; (4) when a part fails (after the
  sender's own retries) the remaining parts are not sent and a WARN names the part — later parts without the
  earlier ones would read as a whole review. Not taken: a loop inside `TelegramSender` (the task forbids it);
  counting Unicode code points (Telegram's limit is closer to UTF-16 length, and the smaller count is the safe
  side); continuing after a failed part. Undo: `TelegramText.cut` and `NightlyReviewJob.push`.
- **SB-037** — Which context ATR does the BUY gate take as "the ATR Claude saw"? Choice: only a positive
  `ctx.atr()`; a null (not available) or a zero/negative one falls back to fetching the bars as before, so the
  rejection reasons ("no ATR: …", "no usable stop") stay exactly as today. Not taken: trusting any non-null
  `ctx.atr()` (a non-positive one would be rejected with a misleading "not enough daily bars"; `ContextAssembler`
  never produces one anyway).
- **SB-035** — Where does "Held without a stop" go, and what if the guards cannot be read? Choice: the line is
  computed by code and, like "Trades in R", sent to Claude inside the summary and appended unchanged after Claude's
  review; quantity is printed without trailing zeros; positions with quantity ≤ 0 are ignored. If
  `findAllGuards` throws, the line reads `Held without a stop: not checked (guards unreadable)` (logged as a
  warning) and the review is still stored and pushed. Not taken: letting the failure stop the whole nightly review
  (a new line would then silence the old ones); printing `none` on failure (D-001: an error is not "nothing").
- **SB-043** — What do "line breaks removed" and "at most 200 characters, `…` when cut" mean exactly in
  `UntrustedText.clean`? Choice: a line break (LF, CR, VT, FF, NEL, U+2028, U+2029) becomes a space so words do not
  run together; every other ISO control character is dropped; the ends are trimmed; the 200 code points include the
  `…` (199 kept + `…`). Not taken: deleting line breaks outright (glues "line one" and "line two" into one word);
  200 code points plus the `…` (the bound would be 201). Unicode format characters (e.g. bidi overrides) are kept:
  removing them also breaks emoji joiners, and they cannot open or close a tag.
- **SB-504 (lab sample statistics)** → no values: n 0, mean 0, std 0, empty t; one value: mean = that value, std 0,
  empty t; zero spread is "all values equal" (not a computed std of 0, which rounding can miss) and then reports the
  value as the mean and std 0. A null array throws `NullPointerException`. Not taken: NaN mean/std for n < 2 (would
  contradict "NaN is refused"); throwing for an empty sample (callers would need a guard for every empty bucket).
  Undo: `SampleStats.of`.
- **SB-957** — Shape of the moved D-004 rule. Choices: (1) `TrailingPolicy.forFill(fill, stop, atr)` in
  `application/trigger` returns `Optional<TrailingLevels>`, empty (stop only) for exactly the SB-013 cases — no ATR
  above zero, no stop, fill not above the stop — with the factors 2R / 1 × ATR / 0.1 × ATR as package-private
  constants, unrounded, values unchanged; (2) `ExecutionService.trailingFor` delegates and writes one info log line
  with fill, stop and ATR when there is no trailing, instead of the former info/warn pair, so the arming conditions
  live only in the policy. Not taken: returning `null` (callers in the backtest would need to know the convention);
  re-checking the conditions in the adapter to keep two log levels (a second copy of the rule). Undo:
  `ExecutionService.trailingFor`.
- **SB-508** — What does `BarView.on(date)` do for a day not after `asOf` that has no bar (weekend, holiday, before
  the first bar)? Choice: it throws `IllegalArgumentException` naming the date and `asOf` (D-001: an error is not
  data); a look into the future stays `IllegalStateException`, checked first. `BarView` is a nested class of
  `PointInTimeBars` (the task allows one source file). Not taken: returning `Optional` or `null` (the task says it
  returns the bar); falling back to the previous bar (a silent substitution a rule cannot see). Undo:
  `PointInTimeBars.BarView.on`.
- **SB-505 (lab bootstrap)** — `Bootstrap.meanInterval(xs, confidence, resamples, seed)` returns an `Interval(lo,
  hi)`; draws from `java.util.Random(seed)` (its algorithm is fixed by the JDK spec, so a seed reproduces across JDKs);
  each resample's mean via `SampleStats` (a constant sample then gives exactly that value); percentiles by nearest rank
  (`floor(B·α/2)`, `ceil(B·(1−α/2))−1`). An empty sample, NaN/infinite values, `confidence` outside (0, 1) or
  `resamples` < 1 throw. Not taken: `SplittableRandom` (algorithm not pinned by the spec); interpolated quantiles
  (no gain at B ≥ 1000); an empty interval for an empty sample (an error is not data). Undo: `Bootstrap.meanInterval`.
- **SB-510** — Details of the lab's CSV format. Choices: (1) empty lines and lines starting with `#` are ignored
  anywhere, so a fixture can say in its first line how it was made; (2) rows of different symbols may interleave
  (one file grouped by date or by symbol both load), and only the dates *within one symbol* must strictly increase —
  a duplicate date counts as unsorted; (3) a file with only the header is an empty dataset (the source answered,
  nothing there), a file without the header throws; (4) volume is a whole number (`1.5` throws); (5) symbols come
  back sorted alphabetically. Not taken: requiring rows grouped by symbol (a by-date export would be refused for no
  safety gain); skipping a bad row (D-001: the whole read fails). Undo: `CsvBarDataset.read(Reader, String)`.
- **SB-520** — how drawdown and the losing streak are counted. Chosen: (1) the cumulative R curve and its running
  peak both start at 0, so losses before the first win count as drawdown (`[-1, -0.5, 3]` → 1.5R); (2) drawdown is a
  positive number, scale 4 HALF_UP like `Expectancy`; (3) a 0R trade is not a loss (as in `Expectancy`) and ends a
  losing streak. Not taken: starting the peak at the first trade's result (would hide an opening loss run); letting
  0R continue a streak (would disagree with `Expectancy`'s win/loss split). Undo: `Drawdown.of`.
- **SB-506** — Shape of the Bonferroni bar. Choice: `MultipleTesting.requiredAbsT(variants, alpha)` =
  `inverseNormal(1 - alpha / (2 · variants))`, with Acklam's approximation alone (relative error < 1.15e-9, no
  refinement step); `variants < 1`, `alpha` outside (0, 1) and `p` outside the open (0, 1) (or NaN) throw
  `IllegalArgumentException`. Not taken: a Halley refinement with `erfc` (a second approximation to maintain, not
  needed for 1e-6); returning infinity at p = 0 or 1 (a bar of infinity would silently mark every rule NOISE). Undo:
  `MultipleTesting`.
- **BT-007** — `ScreenMetrics.atrPercent(bars, last)` measures ATR against a price that is not one of the bars, and
  `ScreenMetrics.advMillions(List<Bar>)` takes bars `ScreenRule` does not know. Choice: `ScreenRule` also has a
  public `atrPercent(bars, reference)` that the old method delegates to (behaviour unchanged, same exceptions);
  `atrPercent(bars)` is the scale-free one the backtest uses. `advMillions` converts each `Bar` to a `DailyBar` with a
  placeholder date and open = close (ADV reads the volume alone). Not taken: changing the screener to the last close
  (changes its output; the later R3 screener task decides); an ADV over raw volumes (a second signature of the rule).
- **BT-001** — Membership boundaries of `ListedUniverse`. Choice: a symbol is a member from its listing date to its
  delisting date, **both inclusive** (the delisting date read as the last trading day), like `TimeSplits.Period`;
  a delisting on the listing day is one trading day, only a delisting strictly before the listing is refused; a
  symbol may have several listings (relisting) and `delistedCount` counts distinct symbols. `Listing` is a nested
  record of `ListedUniverse` (the task's paths allow no separate file). Not taken: a half-open `[listed,
  delisted)` range (fits a "first day not traded" source; switch if the loader's source means that). Undo:
  `ListedUniverse.Listing.covers`.
- **BT-034** — How does `PriceScale.shares` round a share count that a split leaves fractional (a 3-for-2 split of
  101 shares, or a provider that rounds the adjusted close: 101.01 raw → 50.51 adjusted gives 199.98 for 100 shares
  across a 2-for-1)? Choice: compute `shares × raw(entry) × adjusted(day) ÷ (adjusted(entry) × raw(day))` exactly
  and round once to the nearest whole share, half up, so rounding noise in adjusted closes never loses a share.
  `scale` and `raw` use `MathContext.DECIMAL64`; a zero close throws `IllegalStateException`; a day before the entry
  or negative shares throw `IllegalArgumentException`. Not taken: floor (the broker's cash in lieu, but it turns a
  rounded adjusted close into one share less after every clean split); returning a `BigDecimal` of shares (live
  share counts are `long`). Undo: `PriceScale.shares`.
- **BT-010** — Details of `BarFills` that D-010 §3 leaves open. Choices: (1) `exit(guard, symbol, bar, entryBar)`
  is static and `entryBar` is a `boolean`; `Fill(ExitType type, BigDecimal price)` is a record nested in `BarFills`
  (the task's paths allow one file); (2) a fixed take-profit is filled like the other levels (at the open when the
  open fires it, else at its level); (3) slippage is the public constant `SLIPPAGE_BPS = 10`, applied as
  `price × 0.999` (a long exit sells), unrounded; (4) on the entry bar the low goes through `ExitGuard.onPrice` and a
  non-stop signal is dropped — the guard then counts that level as fired, which needs an activation or take-profit
  at or below the day's low, i.e. below the entry at its open, so it does not happen with levels set from the entry.
  Not taken: a slippage parameter (the signature has four arguments; `SimulationConfig` of BT-011 may pass one
  later); a stop-only check outside `ExitGuard` (a second copy of the stop rule). Undo: `BarFills.exit`.
- **BT-003** — How does `LookAheadCheck` catch a rule that kept a reference to the full bar lists, and what does it
  name? Choices: (1) the bars after the day are replaced **in place** in the caller's lists (seeded random valid
  bars, same dates) and put back in a `finally`, so a rule holding the lists sees the change; an unmodifiable list is
  refused with `IllegalArgumentException` naming the symbol; (2) the rule runs twice on the original bars first and
  a different answer fails as "not deterministic"; (3) after a change with all futures replaced, each symbol's future
  is replaced alone (sorted order) and the first symbol that changes the result is named with the day, else the
  first differing candidate's symbol; (4) `RuleInput` refuses views of different days; `Candidate` refuses a blank
  symbol and null fields; the "best first, ties by symbol" order is a contract of `EntryRule`, not checked here.
  Not taken: fresh copies of the lists (a rule holding the originals would pass unnoticed). Undo:
  `LookAheadCheck.rankWithFutureReplaced`.
- **BT-002** — What does `LiquidityFilter` take, and what does it say for a symbol with no raw bar on D? Choice: a
  static `passes(PointInTimeBars.BarView raw)` on the raw series only, as of D (the view makes a bar after D
  unreachable; the adjusted series is not needed for either test); no bar on D → `false` (D-010 §5: the universe is
  the symbols with a bar on D), like fewer than 20 sessions before D; the average is compared exactly as
  sum ≥ 20 M × 20. Not taken: throwing on a missing bar (a data condition, not a caller bug); returning a reason
  (no caller yet needs it). Undo: `LiquidityFilter.passes`.
- **BT-013** — `FeeFunction` names its arguments KZT, but the backtest account is USD (fx 1), so which scale does
  the fee converted back to USD get? Choice: `FeeModelFees` divides `FeeModel`'s KZT total by
  `FxConverter.rateOf(USD)` at scale 4, HALF_UP (the scale `FeeModel` itself uses). Not taken: an unrounded
  division (fails on non-terminating rates); rounding to cents (loses the per-share part on small orders).
- **BT-004** — Which symbols does R0 draw from, how is it scored, and is the seed a parameter? Choice: every symbol
  whose adjusted view has a bar on the day (D-010 §5: the universe is the symbols with a bar on D), each with a
  random score in [0, 1) at scale 9, best first, ties by symbol; the stream is a `SplittableRandom` seeded by a
  SplitMix64 mix of seed and day, drawn in symbol order (so neither earlier calls nor the map's order matter);
  `parameters()` is empty and the seed is read from `seed()` (D-010 §8: the seed is no variant). Not taken: one
  stream per rule instance (depends on call history); the seed in `parameters()` (would count each seed as a
  variant in BT-016); a per-symbol stream (no caller needs it). Undo: `RandomRule.rank`.
- **BT-005** — Details of R1 that D-010 §7 leaves open. Choices: (1) only the adjusted bars are read (highs and
  returns are not level-dependent, D-010 §4); (2) the universe filter is not applied inside the rule (D-010 §5 makes
  it a separate port; the engine combines them); (3) the 60-session return is `close(D) ÷ close(D − 60) − 1` at
  `DECIMAL64`, and a zero base close makes the symbol no candidate; (4) no bar on D → no candidate; (5) the high of
  D itself is not in the 20-session window. Not taken: filtering liquidity in the rule (would duplicate
  `LiquidityFilter`'s place). Undo: `MomentumRule.evaluate`.
- **BT-033** — What shape do "adjusted and raw bars" take in `Ranking.top`, and what about gaps? Choice:
  `top(rule, Collection<String> members, Map<String, PointInTimeBars> adjusted, Map<String, PointInTimeBars> raw,
  day, n)` — callers looping over days build each `PointInTimeBars` once; a member without a raw series is skipped
  (no bar on D, like `LiquidityFilter`); a member that passes liquidity without an adjusted series throws (the store
  keeps both, D-001); when no member passes the rule is not called and the result is empty; a candidate the rule was
  not given throws (it would bypass liquidity). Not taken: `Map<String, List<DailyBar>>` (re-copies every series
  every day); skipping a missing adjusted series silently (hides a broken store). Undo: `Ranking.top`.
- **BT-011** — Details of the simulation loop that D-010 leaves open. Choices: (1) `SimulationConfig.slippageBps`
  must equal `BarFills.SLIPPAGE_BPS` (10) and is refused otherwise, because the exits are filled by `BarFills` with
  that constant — a different entry slippage would silently mix two values; (2) "current equity" for sizing is the
  equity at the previous close and the spendable cash is the cash before the open (no look-ahead); (3) a top
  candidate already held gives way to the next candidate of `Ranking.top` (asked for held + 1), one position per
  symbol; a top candidate without a usable stop or with a size below one share is skipped and counted, and the next
  candidate is **not** tried that day; a candidate with no bar on the entry day is skipped and counted too; (4) the
  net result is `RMultiple.netResultKzt` with sold = bought = the shares sold (the whole position, so the whole buy
  fee counts even after a split); (5) equity marks each position at the raw close of its last bar on or before the
  day, shares by `PriceScale.shares`; (6) the calendar is every date with an adjusted bar in `[start, end]`; no
  decision on the last day. Not taken: trying the next candidate after a skip (more entries than the rule's top);
  a slippage parameter in `BarFills` (outside the task's paths). Undo: `Simulation.Run.decide` and
  `SimulationConfig`.
- **BT-011 (7), fix round 1** — `BuySizing` bounds the shares by `floor(spendable / price)` and leaves out the buy
  fee, so a buy limited by cash could cost more than the cash (review D1). Choice: the simulation passes as
  `spendable` the cash net of the fee on the most shares the cash could buy (`Simulation.Run.cashNetOfBuyFee`);
  with a fee that does not fall as quantity and notional grow, the buy then never exceeds the cash. Not taken:
  changing `BuySizing` itself (it is also the live path and "how a verdict becomes a trade" needs a D-NNN — filed
  as tech debt `2026-12-01-BT-011-1`); dropping one share after the fact (a second sizing rule). Undo:
  `Simulation.Run.cashNetOfBuyFee`.
- **BT-006** — Details of R2 that D-010 §7 leaves open. Choices: (1) only the adjusted bars are read (averages and
  distances are not level-dependent, D-010 §4); the universe filter is not applied inside the rule (D-010 §5);
  (2) the 100-session simple average is of the closes up to **and including** D, compared strictly (equal is not
  above); (3) "three lower closes" means each of D−2, D−1, D strictly below the close before it; (4) the 5-session
  high is the highest adjusted **high** (not close) of D−4…D, D included; (5) the score is
  `(high − close) ÷ high × 100` at `DECIMAL64`, and the deeper pullback ranks first (`EntryRule`: higher score is
  better); (6) fewer than 100 sessions up to D, no bar on D or a zero high → no candidate. Not taken: an average or
  high window ending at D−1 (D's own bar is known on its close, D-010 §3); ranking the shallowest pullback first.
  Undo: `PullbackRule.evaluate`.
- **BT-008** — Details of R3 (`ScreenPassRule`) the task leaves open. Choices: (1) score = −|ATR% − 3| (scale 2),
  higher is better, ties by symbol — the task's "closest to 3 %" in the `Candidate` convention; (2) `parameters()` =
  `{maxPrice}` only — the screener's constants live in `ScreenRule` and are not variants; (3) a symbol is skipped,
  not an error, when the adjusted or raw view has no bar on D (D-010 §5) or the adjusted history is too short for an
  ATR (`ScreenRule.atrPercent` throws "no ATR (n bars)"; a new listing is "nothing yet", not a broken source);
  fewer than 60 bars but at least 15 are used as they are, like the screener, which takes what Alpaca returns.
  Not taken: requiring a full 60-bar window (the screener does not); a positive score such as 1 − distance
  (arbitrary offset). Undo: `ScreenPassRule.rank`.
- **BT-012** — Details of the simulation's risk limits and earnings blackout that D-010 §2 leaves open. Choices:
  (1) both are checked at the **decision** on day D (the live verdict's moment), for the first candidate not held:
  the blackout first, then `RiskLimitEvaluator.evaluate` with a BUY verdict; a blocked candidate is skipped and
  counted (`Result.skippedEarnings`, `Result.skippedRisk` by `RejectionReason`) and no other candidate is tried that
  day, as BT-011 (3) does for a skip; (2) the `RiskContext` is the account after D's close: trades today = entries
  and exits on D, open positions after D's exits, symbol not held, notional 0 (the size is only known at the entry;
  concentration sizes, it does not reject), daily P&L = net results of the trades closed on D ÷ equity at the
  previous close, scale 6 HALF_UP — realised only, as the live path's `DailyPnlStore`; `now` = D at 00:00 UTC (only
  the SELL holding rule reads it); (3) the blackout's "today" is D, its N is the constant
  `SimulationConfig.EARNINGS_BLACKOUT_TRADING_DAYS = 2` (D-006 starting value, not a run parameter);
  `earnings == null` means no data (`Result.earningsBlackout` = "earnings blackout: not applied (no data)"), a
  symbol missing from the map has no earnings; (4) `SimulationConfig` keeps BT-011's five-argument constructor (no
  earnings data) and gains `builder(startEquity, fees)` with trailing on, `RiskLimits.defaults()`, 10 bps, no
  earnings data. Not taken: checking at the entry's open (trades and P&L of the entry day are still zero then, so
  the trade cap and the loss stop would never fire); mark-to-market daily P&L (the live rule is realised only);
  trying the next candidate after a rejection. Undo: `Simulation.Run.allowed` and `riskContext`.
- **BT-019** — Details of `HistoryStore` the task leaves open. Choices: (1) `append` merges by date and a given bar
  replaces a stored bar of the same date (the newest fetch wins); two given bars of one date throw
  `IllegalArgumentException`; (2) a missing file is "no bars yet" (empty list), a damaged file or one holding another
  symbol's rows is a `SourceFailureException` (D-001); (3) symbols must match `[A-Za-z0-9][A-Za-z0-9.-]*` and not end
  in `.raw`, so no symbol can escape the root, clash with `_benchmark` or with a `.raw.csv` file; (4) `symbols()` is
  the union of symbols with an adjusted or a raw file, `lastDate(symbol)` reads the adjusted series
  (`lastDate(symbol, Series.RAW)` for the other); (5) a leading `~` in `SIGNALBOT_DATA_DIR` means the home directory,
  a blank value means unset; (6) writes go to a temp file in the same directory, then an atomic move. Not taken:
  keeping the stored bar on a duplicate date (a corrected bar from the source would never land); separate classes
  per series (one store is what BT-021/BT-022 name).
- **BT-014** — Details of `BacktestMetrics` that D-010 §8 leaves open. Choices: (1) the record holds the
  `Expectancy` and `Drawdown` values themselves (no copied fields), and the interval as `Optional<Bootstrap.Interval>`,
  empty with no trades; (2) bootstrap constants `CONFIDENCE = 0.95`, `RESAMPLES = 10_000`, `SEED = 42`, the R values
  passed as `double`; (3) gross result = Σ (net result + fees), fee share = Σ fees ÷ gross result, scale 4 HALF_UP,
  empty when the gross result is 0 or below; (4) trades are taken in the order given (`Simulation.Result` gives
  closing order) for the drawdown. Not taken: a fee share of |gross| or a negative share for a losing run (reads as
  a meaningful percentage when it is not); 1 000 resamples (cheap either way, 10 000 makes the bounds steadier).
  Undo: `BacktestMetrics.of`.
- **BT-017** — Details of the status that D-010 §8 leaves open. Choices: (1) `RuleStatus.of(SampleStats train,
  BacktestMetrics test, int variants, BigDecimal r0MedianExpectancy)` returns the status with a one-line reason; the
  bar is `MultipleTesting.requiredAbsT(variants, 0.05)` (α of SB-506) and is met at equality (`|t| ≥ bar`, as
  D-010 says "at least"); (2) a train sample without a t (fewer than two trades or no spread) does not meet the bar;
  (3) a run that meets everything except "E > R0's median" is NOISE, and CANDIDATE is given for a wide interval or
  fewer than 30 trades regardless of R0 — D-010 lists CANDIDATE's shortfalls as exactly those two; (4) "the interval
  includes 0" is read as lower bound ≤ 0. Not taken: CANDIDATE for any shortfall after the train bar and E > 0 (the
  task's "not the rest" reads that way, D-010's text does not); an empty R0 median (BT-015 is not merged; the caller
  passes a number). Undo: `RuleStatus.of`.
- **BT-015** — Details of `Benchmarks` that D-010 §8 leaves open. Choices: (1) R0 runs `RandomRule` with seeds 1…20
  (constants `FIRST_SEED`, `LAST_SEED`) through one `Simulation` on the caller's config and data; each seed's E is
  `BacktestMetrics.of(trades).expectancy().expectancy()`, and the median of 20 is the mean of the 10th and 11th,
  scale 4 HALF_UP; the result keeps every seed's E in seed order; (2) buy-and-hold takes the bars dated in
  `[start, end]`, buys at the first one's open and values each close: total return `(last close ÷ first open − 1) ×
  100`, maximum drawdown = the largest fall below the running peak in % of that peak, on the curve "first open, then
  every close" (no intraday lows), both scale 4 HALF_UP; (3) no fees and no slippage on buy-and-hold (it is the
  market's own return); (4) no bar in the period, dates not strictly increasing or a zero first open throw
  `IllegalArgumentException` (an empty benchmark is no benchmark); the symbol defaults to `"SPY"`, a label only (the
  store's `BENCHMARK_SYMBOL` lives in `adapters`). Not taken: drawdown on daily lows (harsher than any holder's
  marked curve); fees on buy-and-hold (would need a share count and an account). Undo: `Benchmarks`.
- **AUTO-20261201-3** — What does an add-on BUY (a BUY fill of a symbol that already has a stored guard) do to the
  stop? Choice: keep the higher of the stored stop and the new execution's stop, for `PositionGuardStore.upsert`, for
  `TrailingPolicy.forFill` and for `ExitGuard.arm` / `armTrailing` (`ExecutionService.stopNeverLowered`), logged at
  INFO; a missing new stop counts as lower than a stored one. The paper trade itself still records the execution's
  own stop. Not taken: rejecting a BUY of a held symbol as the backtest does (`Simulation.decide`; would break
  `LiveDecisionHandlerAtrTest.concentrationCapsTheSizeInsteadOfRejecting`); leaving it (the stop moves down,
  against README and D-002). Undo: revert the commit.
- **AUTO-20261201-4** — Which daily P&L the backtest's daily loss stop reads. Choice: (a) mirror the live path
  (`LiveDecisionHandler.riskContext`: the ledger's realised P&L, gross of fees, ÷ the portfolio's total value now) —
  `Simulation` sums the gross realised result (proceeds − raw entry × shares bought) of the trades closed on D and
  divides it by the marked equity after D's close. This replaces BT-012 (2)'s "net results ÷ equity at the previous
  close". Not taken: (b) change the live path to net ÷ previous close (touches the ledger, /pnl and the nightly
  review); (c) keep two definitions (the backtest would measure a stop that does not trade). Whether the live stop
  should count fees is a question for Aika. Undo: revert the commit (`Simulation.Run.riskContext`).
- **BT-022** — Question: does `StoreUniverse` reread the store on every `symbolsOn` call, or index it once?
  Choice: it reads every symbol's split-adjusted series once, on the first call, and keeps a per-symbol set of
  dates; a new load needs a new instance. Membership follows the adjusted series (a symbol with only a `.raw.csv`
  is not a member), and "empty store" means no stored adjusted bar at all (files with a header only count as empty).
  Not taken: (a) reread per call (a backtest asks for thousands of days over thousands of files); (b) index in the
  constructor (an empty store would fail at wiring time, not at use). Undo: change `StoreUniverse.index()`.
- **BT-020** — what shape the assets list takes, and what counts as malformed. Choice: `AlpacaAssetsMapper.toSymbols`
  returns an unmodifiable `SortedSet<String>` (sorted, duplicates collapsed, like `MarketUniverse.symbolsOn`); an
  entry whose `symbol`, `status` or `exchange` is missing/blank/not text, whose `tradable` is not a boolean, or a
  response that is not an array throws `SourceFailureException("alpaca", …)` naming the entry's index; an entry that
  is well-formed but inactive, non-tradable or on another exchange is simply dropped. Not taken: (a) a `List` in
  response order (BT-021 chunks by 100 and a stable order makes runs reproducible); (b) skipping malformed entries
  silently (D-001: errors are not data). Undo: change the return type in one class.
- AUTO-20261201-22 / #161: the stop-never-lowered rule lives in `StopNeverLowered`, used by the fill and by the BUY
  prompt (решено без Aika, summary 2026-12-02); undo: revert the commit. Also decided in AUTO-20261203-2: the
  `Kept stop X (held position; new stop Y)` line shows for any BUY with a higher held stop, also one without sizing
  facts; if the stored guards cannot be read, the prompt goes out without the line (the fill still applies the rule).
- AUTO-20261202-2 / #169: the filled quantity is written by `ExecutionStore.setFillQuantity` after `applyAt`;
  `markFilled` stays the race guard (решено без Aika, summary 2026-12-02); undo: revert the commit.
- AUTO-20261203-3 / replaces AUTO-20261202-3 (#171): PENDING executions count against the limits (decided without
  Aika). Every PENDING row is one trade of today; each distinct symbol of a PENDING BUY that is neither held nor the
  verdict's own symbol is one open position; each PENDING BUY's `quantity × refPrice` (USD → KZT via `FxConverter`)
  is not spendable for the BUY size. Read once per verdict (`ExecutionService.pending()`) in `LiveDecisionHandler`.
  "May a paper BUY take cash below zero?": (c) prevent it where the size is decided; not taken (a) the wallet refuses
  such a BUY or (b) caps it, since a fill the operator confirmed is a fact the journal must hold. The wallet,
  `RiskLimitEvaluator`, `BuySizing` and every starting value are unchanged. Written here, not as a `D-NNN` as the
  task asked, because `docs/backlog/README.md` reserves `D-NNN` entries for Aika. Undo: revert the commit.
- AUTO-20261203-7: does a loss-cutting SELL count against "Max 2 executed trades per day"? Choice: (b) a SELL of a
  held symbol with `sellRealizesGain=false` skips the `MAX_TRADES_PER_DAY` check in `RiskLimitEvaluator` (the same
  split the 24h holding rule uses; it only lowers risk, D-009); a gain-taking SELL, a SELL of a symbol not held and
  every BUY stay limited, and an executed loss cut still counts toward later trades. Not taken: (a) keep blocking it
  (the losing position stays open until the stop); (c) exempt every SELL (gain-taking churn would be unlimited).
  Written here, not as a `D-NNN` as the task asked, because `docs/backlog/README.md` reserves `D-NNN` entries for
  Aika. Undo: remove the `&& !(action == SELL …)` condition in `RiskLimitEvaluator.evaluate` (one line).
- AUTO-20261203-5: T3 is not raised for a symbol that is not held when `earnings-blackout-trading-days` is on
  (> 0) and ≥ `earnings-within-trading-days` (its BUY is certain to be REJECTED by D-006, so the Claude call is wasted); a held
  symbol still gets T3, and an absent or failing portfolio reader dispatches every symbol (logged). The poller's
  "today" is now the `America/New_York` date of the injected `Clock`, as D-006 counts it (decided without Aika).
  Not taken: (a) keep calling Claude for every symbol (paid calls with no possible trade); (c) narrow the trigger
  window (a starting value, only by backtest, D-005). No parameter and no trade changes. Undo: remove the one `if` in
  `EarningsPoller.poll`.
- AUTO-20261205-12: In AUTO, a PENDING execution whose fill at the last price finds no price (`NO_PRICE`) and is
  at or past `execution.timeout` is marked EXPIRED in that sweep, as MANUAL already does and as `execution.timeout`
  and the README (PENDING → EXPIRED) describe (decided without Aika). A row with a price is still filled past the
  timeout; the order of checks for it is unchanged. Not taken: (b) keep retrying every 15 s (today: filled hours or
  days later at whatever price then comes back); (c) a new FAILED state (a schema change). Undo: remove the
  `NO_PRICE` branch in `ExecutionService.sweep`.
- **AUTO-20261205-10** — What does a BUY do when the context has no market price (no `MarketDataFeed` bean, so
  `ContextAssembler` gives no snapshot)? Choice: (a) REJECTED "no market price (no market data feed)" at the top of
  `LiveDecisionHandler.handleBuy`, before the earnings calendar and the price history are asked — the D-001/D-002
  pattern of "no ATR → REJECTED", and D-009 (the model's numbers never set the size or the stop band). A SELL without
  a snapshot is unchanged (a protective or loss-cutting SELL is never blocked by a missing feed). Not taken: (b) keep
  pricing at the model's `entry` (today's behaviour, contradicts D-009); (c) the prior close from `PriceHistory` (a
  stale price and a second fallback rule). Undo: remove the guard in `handleBuy`.
- AUTO-20261205-11: what does a partial SELL (D-003 caps a SELL at the held quantity, so some shares can remain) do
  to the stop? Choice: (a) keep the stored guard and the armed exit guard unchanged while the paper position still
  holds shares; only a SELL that empties the position deletes and disarms them. `ExecutionService` reads
  `PositionStore` inside the fill transaction, after the wallet booked the SELL; built without it (old
  constructor), every SELL clears as before. Not taken: (b) delete it on every SELL (the remaining shares ran with
  no stop, against D-002); (c) re-arm with a recomputed stop (the stop is set at entry and never moved, D-002).
  Undo: revert the commit.
- AUTO-20261205-17: what does a BUY do when its fill price (operator's price or the AUTO last price) is at or below
  the execution's own stop? Choice: (a) refuse it before the fill transaction — the row is marked FAILED ("fill … at
  or below the stop …"), nothing is booked, no guard is stored or armed (D-002: a stop above the entry is no stop).
  The check uses the execution's stop, not an add-on's kept stop; a fill one tick above the stop fills as before;
  SELLs are unchanged. Not taken: (b) book it and let the exit guard sell at once (today: a fee-only loss booked as a
  real trade); (c) re-size at the fill price (a new sizing rule, D-005). Undo: remove the guard in
  `ExecutionService.applyFill`.
- **AUTO-20261205-15** — Should the autonomous switch (D-011) also require the market-data feed? With
  `alpaca.enabled=false` there is no `MarketDataFeed`, `PriceHistory` or `MarketClock`: no price triggers, every
  BUY rejected, no exits, AUTO fills without a price, while news and earnings triggers still spend Claude calls.
  Choice: (a) a fourth startup check, `alpaca.enabled must be true`, through a new 4-argument
  `AutonomousMode.violations`; Spring uses the new constructor with `AlpacaProperties`, the old 5-argument
  constructor passes `null` and skips the check; the 3-argument `violations` is unchanged. Not taken: (b) check
  that a `MarketDataFeed` bean exists (ties the check to wiring, not to the flag the operator sets); (c) leave it
  (a half-on loop, against D-011). Undo: remove the alpaca branch in `AutonomousMode.start`.
- **AUTO-20261206-8 — A model number's range (2026-12-10, decided without Aika).** `ClaudeVerdictParser` turned
  any number from Claude into an unbounded `BigDecimal`; `"stop": "1e-100000000"` then stalls exact arithmetic in
  `StopPolicy`/`BuySizing`. Choice: (a) `decimalOrNull` throws `DecisionFailedException("'<field>' is out of
  range: …")` when `scale()` is above 12 or below −12, or `precision()` is above 30 (D-001: an unusable answer
  throws). Not taken: (b) round every number to 6 decimals (a substituted value); (c) leave it. Undo: remove the
  bounds check in `decimalOrNull`.
- **AUTO-20261205-16** — Does AUTO fill a BUY while the US market is closed? Choice: (a) no — in AUTO, a BUY due
  for the fill is held while `MarketClock.isOpen(Venue.US, now)` is false or the clock throws (WARN), and it
  expires at `execution.timeout` as MANUAL does; the clock is asked at most once per sweep; SELLs (EXIT and VERDICT)
  fill at any hour; MANUAL is unchanged; with no `MarketClock` bean (Alpaca disabled) or the old constructors, AUTO
  behaves as before. Not taken: (b) also gate SELLs (a held position would lose its stop overnight); (c) leave it
  (a night-time BUY books a stale after-hours price, against D-004's "paper no better than real"). Undo: remove the
  check in `ExecutionService.sweep` or wire no clock.
- **AUTO-20261206-11** — May autonomous paper mode (D-011) run with `portfolio.source` FILE or PRIVATE? AUTO fills
  book only the paper wallet, but `ExitGuardHandler` and `LiveDecisionHandler` read the `PortfolioReader` chosen by
  the source: a paper position is invisible to the exit guard (no SELL, no stop) and sizing reads another account.
  Choice: (a) refuse to start — a fifth startup check, `portfolio.source must be paper`, through
  `AutonomousMode.portfolioViolation`; Spring uses a new 7-argument constructor with `PortfolioProperties`, the old
  5- and 6-argument constructors pass `null` and skip the check (kept because existing tests use them). Not taken:
  (b) make the exit handler and live path always read the paper wallet (changes trade paths); (c) leave it (a
  half-on loop, against D-011). Undo: remove the portfolio branch in `AutonomousMode.start`.
- **AUTO-20261206-9** — What happens to a BUY fill that would risk more than the D-003 hard cap (sized for 1R at
  the verdict's entry, filled later at a higher price with the same quantity)? Choice: (a) refuse it — in
  `ExecutionService.applyFill`, a BUY with a stop and `sizing.riskPerShare` filled more than
  `riskPerShare × riskPerTradeCapPct ÷ riskPerTradePct` (from `RiskLimits.defaults()`, = 2× today) above its own
  stop is marked FAILED ("… hard cap …") and books nothing; a BUY without sizing facts and every SELL fill as before.
  Not taken: (b) re-size at the fill price (a second sizing rule next to `BuySizing`); (c) book it (today; the trade
  risks more than the cap D-003 says code never exceeds). Undo: remove `overHardCap` in `ExecutionService`.
- **AUTO-20261206-10** — What is one "trade" in the expectancy, now that a position can be sold in parts? Choice:
  (a) one closed position — the fills of one symbol from the first BUY until the held quantity returns to 0 (or
  below) — with R = the sum of its SELLs' `result_r` (scale 4, HALF_UP), because each SELL is already measured
  against the whole position's 1R and D-003/README speak of "each closed trade"; a position with any SELL without R
  counts once in "without R"; open positions count in neither; a SELL with nothing tracked as held closes alone, as
  before. Rule in `ClosedPositions`; `TradeQueryStore.closedResultsR`/`closedWithoutRCount` keep their signatures.
  Not taken: (b) one SELL per trade (old behaviour: a position sold in two halves at +1R showed n = 2, E = 1R);
  (c) weighting each SELL by its share (no other place weights R). Undo: restore the two query methods.
- **AUTO-20261206-13** — How is a fractional model SELL quantity made whole (D-003 "Whole shares only")? Choice:
  floor it in the SELL branch of `LiveDecisionHandler.handle` (2.5 → 2); a floor below one share is REJECTED
  ("SELL quantity … is below one share") and never submitted; a whole quantity is submitted unchanged. Not taken:
  rejecting every fractional SELL (loses a valid exit); rounding half up (could sell more than the model asked,
  D-009). Undo: remove the floor in `LiveDecisionHandler.handle`.
- AUTO-20261207-4: the task's `expect` builds `new SourceFailureException("alpaca down")`, but the class only takes
  `(source, message)` and its message is `source + ": " + message`. Choice: the failure text shows
  `getMessage()` unchanged, so the test uses `new SourceFailureException("alpaca", "down")` and expects
  `… could not be built: alpaca: down. …`. Not taken: adding a one-argument constructor (outside the task's paths);
  printing only the part after the source (hides which feed failed). Undo: change `NightlyReviewJob.reason`.
- AUTO-20261209-19: an add-on BUY filled between its own stop and the held position's kept stop (e.g. own stop 88,
  kept 95, fill 94) was booked and armed a stop above the entry for the whole position. Choice: refuse the fill
  (row FAILED, "… at or below the kept stop … of the held position"), checked in `ExecutionService.applyFill` right
  after the execution's own-stop check; a failing guard read before the fill skips the check (as before). Not taken:
  book it and let the stop fire (sells the whole position on the next tick); arm the new lower stop for the add-on
  (breaks "the stop is never moved down"). Undo: remove the kept-stop check in `applyFill`.
- AUTO-20261209-18: a second BUY or model SELL verdict for a symbol that already has a PENDING execution of the
  same action. Choice: REJECTED with "a <action> of <symbol> is already PENDING (execution <id>)", checked in
  `LiveDecisionHandler.handle` before sizing and limits; nothing is submitted and the first prompt stays. Exit SELLs
  (`ExitGuardHandler`) do not pass this check. Not taken: counting the PENDING BUY in the concentration cap and
  letting 1R stack; expiring the older row and submitting the new one. Undo: delete the `samePending` check.
- AUTO-20261209-12: what autonomous mode does when the D-006 earnings blackout is on
  (`signalbot.risk.earnings-blackout-trading-days` > 0) but there is no earnings calendar
  (`signalbot.finnhub.enabled=false`, so `LiveDecisionHandler` silently skips the blackout on every BUY). Choice:
  refuse to start, with a message naming both ways out (`finnhub.enabled=true` or the blackout set to 0), as D-011
  already does for every other half-on state. Not taken: a WARN line in the startup banner (an unattended run would
  still trade into earnings); nothing (the rule stays silently off). Undo: drop `earningsCalendarViolation` from
  `AutonomousMode.start`.
- AUTO-20261210-6 — what does AUTO do with a protective exit (source `EXIT`) that finds no price until
  `execution.timeout`? Choice: keep it PENDING and retry every sweep until a price comes (the behaviour before #218,
  for EXIT rows only; WARN "kept PENDING" each sweep), because the guard was already disarmed and deleted when the
  exit was submitted, so expiring it leaves the position with no stop for ever. VERDICT BUY/SELL rows still expire at
  the timeout; MANUAL is unchanged. Not taken: expire and re-arm the stored guard (re-fires at once, a new prompt every
  sweep); expire as before (unguarded position). Undo: remove the `row.source() == ExecutionSource.EXIT` branch in
  `ExecutionService.sweep`.
- AUTO-20261210-12: Jackson's `getOriginalMessage()` still carries a location for an unclosed object
  ("expected close marker for Object (start marker at [Source: REDACTED …; line: 1, column: 1])"), so the
  "without `[Source:`" goal was not met by the instruction alone. Choice: `ClaudeVerdictParser` also drops a
  parenthesised group containing `[Source: …]` from the reason. Not taken: leave it (the operator still sees
  "REDACTED"); a hand-written message per Jackson error type (more code, breaks on Jackson upgrades). Undo: remove
  the second `replaceAll` in `ClaudeVerdictParser.oneLine`.
- **AUTO-20261211-2 — What `signalbot.finnhub.enabled` accepts (2026-12-11, decided without Aika).** A `boolean`
  bound `1`/`yes`/`on` as true while `@ConditionalOnProperty(havingValue = "true")` loaded no Finnhub bean, so the
  D-011 autonomous check saw "enabled" with no earnings calendar. Choice: `FinnhubProperties` binds the raw text
  through a `@ConstructorBinding` String constructor; `true`/`false` (any case, matching the condition's
  `equalsIgnoreCase`) are accepted, missing or empty means `false`, anything else stops the start with a message
  naming the property. The boolean canonical constructor stays for code and tests. Not taken: a custom condition
  that also loads the beans on `1`/`yes`/`on` (three Finnhub adapters to change). Undo: delete the String
  constructor.
- **AUTO-20261211-7 — A BUY while a protective exit of the same symbol is PENDING (2026-12-11, decided without
  Aika).** `ExitGuardHandler` deletes the guard when a stop or trailing exit fires, so a BUY filled before the EXIT
  SELL is settled found no kept stop and armed a lower `entry − 2 × ATR` stop for the whole position (against D-002).
  Choice: (a) `LiveDecisionHandler` REJECTS a BUY verdict while a PENDING SELL of the symbol with source `EXIT` waits
  ("a protective exit of … is PENDING (execution …)"); after the exit fills or expires a BUY is handled as before.
  Not taken: (b) let the BUY through and have its fill keep the fired stop (touches `ExecutionService` and the guard
  store); (c) leave it as is (the stop can move down). Undo: delete the `pendingExit` check in
  `LiveDecisionHandler.handle`.
- **AUTO-20261211-17 — Confirming a BUY that was PENDING before a protective exit of the same symbol fired
  (2026-12-11, decided without Aika).** The fired exit deleted the stored guard, so the BUY's fill found no kept stop
  and armed its own, lower stop for the whole position (against D-002). Choice: `ExecutionService` refuses the fill
  (row FAILED, "a protective exit of … is PENDING (execution …)") while a PENDING SELL of the symbol with source `EXIT`
  waits, by operator reply and by AUTO alike; it mirrors AUTO-20261211-7. A failed read of the PENDING rows does not
  block the fill (as the kept-stop read before it). Not taken: let the fill through and keep the fired level as its
  stop (needs the fired level stored somewhere after the guard is deleted; touches the guard store); keep the BUY
  PENDING until the exit settles (AUTO would retry it every sweep). Undo: delete the `pendingExitBeforeFill` check in
  `ExecutionService.applyFill`.
- AUTO-20261212-6: does the daily loss stop also hold when a PENDING BUY is filled? Chosen: yes — `ExecutionService.applyFill`
  refuses a BUY (row FAILED, reason `daily loss stop …`) when today's realized P&L (Asia/Almaty) is at or below −3 % of
  the portfolio total, by operator reply and AUTO alike; the rule is `RiskLimitEvaluator.dailyLossStopHit` /
  `dailyPnlPct`, shared with the verdict-time check. The portfolio is read only on a loss day; a failed read on a loss
  day refuses the BUY ("could not be checked"). SELLs are never checked; a service built with the older constructors
  does not check. Not taken: only in AUTO (the README says the limits live in code, not with the operator); leave it
  (the gap the task describes). Undo: delete the `dailyLossStopBeforeFill` check in `ExecutionService.applyFill`.
- **AUTO-20261212-5 — How the limit check of a verdict sees a verdict handled at the same time on another thread
  (2026-12-12, decided without Aika).** A WebSocket price trigger and a scheduler news or earnings trigger for two
  symbols could both pass the trade, position and cash limits. Choice: one `synchronized (tradeGate)`
  block in `LiveDecisionHandler.handle` around the read of the PENDING rows, the limit checks and both `submit` calls;
  the HOLD branch, the context and the Claude call stay outside. Verdicts are rare, so a few seconds of waiting (the
  earnings calendar and price history calls inside `handleBuy`) costs nothing. Not taken: re-read the PENDING rows
  just before submit (still racy); a database constraint (needs a migration). Undo: remove the `synchronized` block
  and the `tradeGate` field.
- AUTO-20261213-1 — how old a last trade may be for a BUY fill at the last price ("ok" reply and the AUTO sweeper):
  15 minutes (`ExecutionService.MAX_BUY_LAST_PRICE_AGE`, the verdict's own TTL in `ClaudeVerdictParser`). An older
  trade is treated as no price: AUTO retries and expires at the timeout, "ok" asks for a typed price. A `null` `ts`
  and every SELL keep today's behaviour. Not taken: the execution timeout; no limit (as before, paper P&L better than
  real, against D-004's "Why"). Undo: delete the constant and its `if` in `fillAtLastPrice`.
- **SB-302** — Is a snapshot price of zero or below data, and is a present-but-malformed `prevDailyBar.c` a
  failure? Choice: `latestTrade.p` ≤ 0 throws `SourceFailureException("alpaca", …)` like a missing price; a
  `prevDailyBar.c` that is present but non-numeric or ≤ 0 throws too, while an absent or JSON-`null` one gives
  `priorClose = null`. Not taken: passing zero on (D-001: a price of zero looks like data); treating a malformed prior
  close as absent (hides a broken response). Undo: drop the `signum` check in `AlpacaSnapshotMapper.price`.
- **AUTO-20261213-6** — When does the nightly review run, so that no fill falls between two reviews? Choice: the
  `@Scheduled` method is `NightlyReviewJob.runForPreviousDay()` at `0 5 0 * * *` Asia/Almaty, reviewing
  `LocalDate.now(ALMATY).minusDays(1)` over `[that day 00:00, next day 00:00)`; `run()` keeps reviewing today and is
  no longer scheduled. Not taken: widening the 23:30 window (it would still miss fills after the run, and overlap the
  next day's). Undo: move `@Scheduled` back to `run()` with cron `0 30 23 * * *`.
- AUTO-20261213-5: what follows Claude's nightly review text? The whole computed summary (portfolio total, realized
  P&L, counts, fees, today's trades, "Held without a stop", "Trades in R"), not only the last two sections, so every
  booked number reaches the operator verbatim. Not taken: keep `+ computed` (numbers only as Claude's paraphrase).
  Undo: restore `+ computed` in `NightlyReviewJob.run`.
- AUTO-20261213-2 / issue #352: the skipped-exit sentence goes through a new optional `ExecutionResult.note` (option
  a); not taken: text in the Telegram adapter, splitting the task; undo: remove `note` and the WARN (решено без Aika,
  summary 2026-12-13)
- SB-304: what does the Alpaca stream decoder do with a trade message it cannot read (no `t`, unparsable `t`, no
  symbol, missing/non-numeric/non-positive `p`)? Choice: drop that message and log it at WARN once; the other
  messages of the frame still become ticks, and there is no `Instant.now()` fallback. Not taken: throw (one bad
  message would drop the good ones next to it and break the stream callback); keep the current-time fallback (a
  price with a made-up time). Non-positive `p` is dropped too, like `AlpacaSnapshotMapper`. Undo:
  `AlpacaStreamDecoder.problemOf`.
- **SB-401** — Two points the task left open: is the `InsiderFilings` filing-date window inclusive, and may
  `sharesOwnedAfter` be negative? Choice: `[from, to]` both inclusive (like a calendar query), and a negative
  `sharesOwnedAfter` is refused like negative `shares`. An empty `roles` set is allowed (the filing may tick no box).
  Not taken: half-open window (an adapter would have to add a day to ask for "today"); accepting any
  `sharesOwnedAfter` (a negative holding cannot be reported). Undo: the Javadoc of `InsiderFilings` and the
  constructor of `InsiderTransaction`.
- **SB-402** — Points the task left open for `Form4Parser`: which elements are required, several reporting owners,
  other document types. Choice: `transactionPricePerShare` and `officerTitle` are optional (absent or blank → null;
  the domain allows a null price), every other element the task lists is required and its absence throws naming it;
  an absent `isDirector`/`isOfficer`/… flag means "not that role", a value other than `1`/`0`/`true`/`false` throws;
  only the **first** `reportingOwner` is read (a joint filing is usually one person plus their entities — reading all
  would count them as different owners for R4); a `documentType` other than `4`/`4/A` throws; no
  `nonDerivativeTable` → empty list; a DOCTYPE is refused (XXE). Not taken: one transaction per reporting owner
  (inflates the R4 owner count); treat a missing price as an error (gifts and awards have none). Undo:
  `Form4Parser.parse`.
- SB-408: JSON has no comments, so where do the synthetic EDGAR JSON fixtures say they are made up? Choice: a
  `adapters/src/test/resources/edgar/README.md` note; the fixtures keep SEC's exact shape (a `"_comment"` key would
  be an entry that is not a company, which the mapper rightly refuses). Also: a `cik_str` given as a string of
  digits is accepted, a CIK of 0 or more than 10 digits is refused, and the same ticker twice with the same CIK is
  kept once (only two different CIKs throw). Not taken: rejecting string CIKs (SEC sends numbers; refusing a digit
  string would fail on a harmless variation).
- **SB-405** — The task left open which fields identify the original of an amendment, whether amendments are applied
  before or after the purchase filter, and what `valueUsd` does without a price. Choice: key = issuer CIK + owner CIK +
  transaction date + shares (compared by value, so `100` equals `100.00`); amendments are applied first over the whole
  list, so an amendment that turns a `P` into another code removes the purchase; with several amendments for one key
  the last in list order wins; `valueUsd` refuses a transaction without a price (`IllegalArgumentException`), no
  rounding. Not taken: key without issuer (one owner can file for several issuers); filter first (a corrected code
  would leave the wrong purchase in); treat a missing price as zero (a made-up value). Undo:
  `InsiderBuys.openMarketPurchases`, `InsiderBuys.Key`, `InsiderBuys.valueUsd`.
- **AUTO-20261214-19** — How N same-key amended lines (issuer + owner + date + shares) replace their originals. Choice:
  the SB-405 key stays; per key, the amended lines of the last amending filing (accession number of the last
  amendment with that key, in list order) form a group that replaces every transaction with that key, placed where
  the first of them stood, in their own order — one Form 4/A restating two equal-size lots gives two rows, and of two
  Form 4/A filings for one key only the later one counts (SB-405's "last wins" between filings is kept). Not taken:
  pairing originals and amendments one by one in order (guesses which lot a line corrects); adding price to the key
  (a corrected price would no longer find its original); changing the key itself (left to AUTO-20261214-8, which
  corrects share counts). Undo: `InsiderBuys.openMarketPurchases`.
- **SB-403** — Two reporting owners on one Form 4: emit each transaction once or once per owner? Choice: **once**,
  attributed to the first `reportingOwner` (CIK and name), with the roles of **all** owners merged and the first
  non-blank `officerTitle` (refines SB-402, which read the roles of the first owner only). A joint filing reports
  one purchase for a person and the entities they control; merging keeps e.g. "director + ten-percent owner" visible.
  Not taken: one transaction per owner (the same purchase would count as several buyers for R4); first owner's
  roles only (loses the ten-percent-owner flag of the fund). Also pinned: the `derivativeTable` and
  `nonDerivativeHolding` rows give no result; a price given only as a `footnoteId` is null. Undo: `Form4Parser.parse`.
- **SB-406** — The task left open which date a window counts, what "within 10 days" means at the edge, where the next
  window starts and what the input is. Choice: the **transaction date** (`InsiderTransaction` has no filing date; the
  filing-date knowledge of R4 is the caller's, who passes only filings already known); a window is
  `[start, start + windowDays - 1]`, both ends inclusive (10 calendar days); per issuer CIK, a window starts at a
  purchase, a window with ≥ `minInsiders` owners becomes a cluster and the next one starts after it, otherwise the
  start slides to the next later purchase date; the input is any transactions, reduced by
  `InsiderBuys.openMarketPurchases` (one place for "what is a buy"); owners are CIKs in order of first purchase, the
  total sums `InsiderBuys.valueUsd` over every purchase in the window. Not taken: `last - first <= windowDays` (11
  calendar days); fixed windows from the first purchase only (would miss B, C, D on days 9–12 after a lone A on
  day 1); a pre-filtered input (a caller could forget the filter). Undo: `BuyCluster.find`.
- **SB-409** — Details of `SubmissionsMapper` the task leaves open. Choices: the range is on `filingDate`, both ends
  included (R4 counts a purchase on its filing date); rows keep file order (SEC: newest first); a blank `reportDate`
  is `null`, not an error (SEC leaves it empty for some filings); a selected 4/4A row with a blank accession number
  or primary document, or a date that is not ISO, throws; rows of other forms are not checked beyond their form;
  `from` after `to` is `IllegalArgumentException` (caller bug); `filings.files` is ignored as the task says. Not
  taken: filtering on `reportDate` (not when the market learns of it); throwing on a blank `reportDate` (would fail
  on a harmless SEC gap). Undo: `SubmissionsMapper.form4Filings`.
- SB-410: what does `EdgarPaths` accept as CIK, and which document names? Choice: the CIK as a String of 1–10
  digits, with or without leading zeros (`TickerCikMapper` gives `0000320193`, `FormIndexParser` a `long`; both
  fit), written without zeros in the URL; zero is refused. A document must be one non-blank file name with no
  `/`, `\` or `..` (no path escape in a URL built from filing data). Not taken: a `long` CIK overload (a second
  entry point nobody calls yet); free-form document paths (would let index data point outside the filing folder).
  Undo: `EdgarPaths.cikWithoutZeros` / `documentName`.
- **BT-028** — Details of `EdgarClient` the task leaves open. Choices: (1) a daily index answered with HTTP 404 is
  a day without filings (EDGAR publishes none on weekends and holidays), every other failure throws
  `SourceFailureException("edgar", …)` (D-001); every calendar day of the range is asked, no holiday calendar;
  (2) the filing's XML is the one item of `index.json` whose name ends in `.xml` (any case); none or several →
  the filing is skipped and named in `Result.skipped` (like the loader's skipped symbols, D-010 §6), not guessed;
  (3) one row per accession (a Form 4 is listed under the issuer and each owner); the CIK kept is that of the first
  row, which also builds the URLs; the accession is the file name of the index row without `.txt`; (4) the XML is
  saved as `<data dir>/edgar/<accession>.xml`, and its presence is what "already there" means (no request at all);
  `index.csv` is merged across runs (a row already there wins), sorted by filing date, then accession, written via
  a temp file and a move; (5) the data dir is a constructor argument (the caller passes the history root) and the
  environment a `Map`, the pacing measures the gap between request starts. Not taken: throwing on a missing
  daily index (a multi-year range would fail on the first Saturday); picking the first of several XMLs (could save
  the wrong document); a form column in `index.csv` (the task names three; the XML says 4 or 4/A). Undo:
  `EdgarClient.fetch` / `xmlDocuments`.
- **BT-009** — The task left open what "the same cluster is a candidate once" means when a cluster changes after it
  became known, what "on the day it is filed" means for a filing on a day without a session, and which symbol a
  cluster gets. Choice: the rule replays the issuer's filings one filing date at a time; on each filing date the
  issuer's open-market purchases known then, minus every purchase already in a cluster found on an earlier filing
  date ("used"), go through `BuyCluster.find`, and each cluster found uses its purchases. A cluster is a candidate on
  D when it was found on a filing date after the symbol's previous session (the bar before D; with none, D − 1) and
  not after D; its total and reason are those of the fresh purchases. So a fourth owner joining or a late filing
  that moves the window is not new again, and three owners whose purchases were in no candidate become one however
  `BuyCluster.find`'s greedy windows re-cut old purchases around them (review rounds 2 and 3 of PR #386: comparing
  with the previous session's clusters, by window overlap or by fresh owners per window, lost a fresh trio when a
  late filing absorbed or split it). Known edges: an amended (Form 4/A) purchase is a new object and counts as
  fresh; an unused old purchase (e.g. a late filing dated before an old cluster) stays fresh and may join a later
  cluster within its 10 days; a cluster found while its symbol was skipped (no input, no bar) still uses its
  purchases (see `docs/backlog/tech-debt/2026-12-15-BT-009-2.md`). A filing on a weekend or holiday is seen on the
  next session; the symbol is the `issuerTicker` of the issuer's latest known filing; two new clusters of one symbol
  on one day give one candidate, the larger total. The rule stays stateless (recomputes from the constructor's
  filings per day; an issuer with no filing since the previous session is skipped without a replay). Not taken:
  "new since D − 1 calendar day" (loses Saturday and Good Friday filings); exact cluster equality (a fourth owner
  would trigger a second entry); keeping state between `rank` calls (breaks the determinism `LookAheadCheck` asks
  for); "windows overlap" and "fresh owners per full-set window" against the previous session (see above). Undo:
  `InsiderClusterRule.rank` and `newClusters`.
- **SB-601** — Details of the journal text the task leaves open. Choices: (1) R is rounded HALF_UP to two
  decimals and always signed, `+` for zero and above (`+0.00R`), U+2212 below zero; (2) prices are shown as stored,
  never rounded; (3) a reason is put on one line and cut at 250 characters with `…`, so ten entries of the longest
  shape always fit in one 4 096-character message; (4) entries are shown in the order given while they fit and the
  rest are counted in a last line `… N more not shown`; (5) a missing stop reads `stop not recorded`, a missing
  stop source or exit kind is left out; (6) `JournalEntry` rejects an open trade with exit data and a closed one
  without an exit price. Not taken: dropping the reason entirely when long (the reason is the journal's point);
  sorting inside the formatter (the query, SB-602/603, picks the order). Undo: `JournalFormatter` constants.
- **SB-411** — The line must show a filing date, but `InsiderTransaction` has none (open question in
  `docs/backlog/proposals/2026-12-14-analyst.md`), and "last 30 days" names a window. Choices: the caller passes the
  filing date per accession number (`Map<String, LocalDate>`, e.g. built from `SubmissionsMapper` rows) next to the
  transactions; a purchase without one throws `IllegalArgumentException`; the line shows the latest transaction date
  and the latest filing date among the purchases; the class does not filter by date (the window is the caller's
  `InsiderFilings` fetch); the total is rounded half-up to whole thousands (`$1,235,000`; under $500 shows `$0`);
  owners are distinct CIKs; transactions of more than one issuer CIK throw. Not taken: a new `FiledTransaction` type
  here (BT-009 plans one in `application/backtest/rules`; two pairing types would be two places for one rule — move
  it to `application/insider` when BT-009 lands, and this map argument can switch to it); dropping the filing date
  from the line (the task asks for it); the filing date of the last transaction instead of the latest filing (a late
  filing of an older buy is what the market learned last). Undo: `InsiderContextLine.render`.
- **AUTO-20261215-7** — How to make the EDGAR real-clock pacing check deterministic? Choice: `EdgarClient` now
  counts `MIN_INTERVAL` from the end of the previous request (stamped in a `finally` after the HTTP call), not from
  just before it; a request is observed somewhere between those two points, so the observed gap is then at least
  100 ms by construction and the existing `EdgarClientTest.realClockKeepsTheGapToo` stops flaking without being
  edited. Cost: a bulk load is slower by roughly one request latency per request. Not taken: only a tolerance on the
  real-clock assertion (still depends on jitter, and the existing test would keep flaking); measuring through the
  package-private clock in a new test only (same reason). To undo: move the stamp back to the end of `pace()`.
- **SB-604** — Shape of the weekly numbers in R. Choices: (1) input is `WeeklyR.ClosedTrade(exitAt Instant, r)`,
  because `ClosedPositions` carries no exit time; (2) a week is identified by its Monday (Almaty date), weeks without
  trades are not listed, oldest first; (3) within a week trades are sorted by exit time (ties keep input order) and
  each week's drawdown curve starts at 0 on its own; (4) `sumR` is the plain sum, scale 4 HALF_UP. Not taken: an ISO
  year+week label (the Monday is easier to show and sort); a drawdown carried over from earlier weeks (the week would
  then not stand on its own). Undo: `WeeklyR.of`.
- **AUTO-20261215-11** — Which symbol an R4 cluster gets when the latest Form 4's `issuerTicker` is typed in lower
  case, padded or does not match an input (issue #393). Chosen: each ticker is `trim().toUpperCase(Locale.ROOT)`ed and
  the rule walks the issuer's known filings from the newest to the oldest, taking the first normalised ticker that has
  an input whose adjusted bars end on D; none → the issuer is skipped as before. This refines BT-009's "the symbol is
  the `issuerTicker` of the issuer's latest known filing". Not taken: leaving it (a miss on the day a cluster becomes
  known loses it for good); mapping the CIK through `company_tickers.json` (needs an adapter, BT-030 — can replace
  this later). Undo: `InsiderClusterRule.symbolOf`.
- **AUTO-20261215-10** — Should a Form 4/A that restates a purchase already in an R4 cluster count as a fresh
  purchase? Choice: no — `InsiderClusterRule` marks used purchases by `InsiderBuys.Key` (issuer, owner, transaction
  date, shares by value; the SB-405 amendment identity, made public for this), not by object, so a restated purchase
  is used when its original was. This replaces the BT-009 "known edge" (an amended purchase counted as fresh). Not
  taken: leaving it (a correction alone gave a second R4 entry and inflated R4's trade count and E); dropping every
  4/A purchase from the novelty check (a 4/A that reports a genuinely new purchase would be lost). Side effect: two
  separately filed lots with the same key count as one purchase for novelty. Undo: revert the commit
  (`InsiderClusterRule.newClusters`, `InsiderBuys.Key` visibility).
- **SB-606** — How long is a bucket's text bar in `RHistogram`? Choice: one `█` per trade, unscaled, followed by
  the count (`0…+1R ███ 3`; an empty bar for 0). Not taken: scaling to a fixed width (adds a rounding rule to agree
  on; a week's review holds few trades). To undo: change `RHistogram.toText()` only.
- **SB-602** — What is one journal trade, and which fill dates count? Choices: (1) a trade is a position as in
  `ClosedPositions` (filled executions of one symbol from the BUY that opens it while flat until the held quantity
  returns to 0); further BUYs add to it without a new entry, so the entry, its stop and its reason are the opening
  BUY's; (2) the result in R is the position's, computed by `ClosedPositions` from its SELLs' `result_r` (equals
  the closing SELL's own `result_r` when one SELL closes it), null when one SELL has none; (3) dates are the
  `paper_trade.filled_at` (else `resolved_at`) in Asia/Almaty; stop source is shown in lower case (`claude`,
  `atr`); (4) a SELL with nothing tracked as held is left out; (5) entries come oldest opening first, all of them
  (the caller, SB-603, takes the last 10). Not taken: one entry per BUY execution (an add-on BUY would show a trade
  that never closes); summing R in the store (second copy of the `ClosedPositions` rule). Undo: `JournalStore.walk`.
- **SB-605** — Details of the weekly review the task leaves open. Choices: (1) "last finished week" is the ISO week
  (Almaty) of the latest Sunday on or before the run's date, so the Sunday 20:00 run reviews the week ending that
  day and a manual weekday run reviews the previous week; paper SELLs fill at any hour (`ExecutionService`), so an
  exit after the Sunday run still belongs to that week: the next run adds a line `Closed after last week's review
  (since <Sunday> <time>): n, sum = …R` for the previous week's exits from the first scheduled run on its Sunday
  (computed from the same cron property) to its end — those trades stay out of this week's E, drawdown and
  histogram, which keep `WeeklyR`'s ISO week; (2) a trade is a closed
  position as in `closedResultsR()` (AUTO-20261206-10), its exit time the `filled_at` of the closing SELL;
  `TradeQueryStore.closedTradesR()` replays the log through `ClosedPositions` one SELL at a time instead of a second
  grouping rule (quadratic in fills, fine for a paper log); positions without R are left out; (3) "too few trades
  to judge" uses `ExpectancySection.MIN_TRADES_TO_JUDGE` (20) over all closed trades in R, the week's numbers are
  still shown; (4) the week's R distribution is `RHistogram` (SB-606); (5) a store failure gives a warning line
  `⚠ closed trades not available: …` in the message, not an exception; (6) cron property
  `signalbot.trigger.weekly-review-cron`, default `0 0 20 * * SUN`, zone Asia/Almaty. Not taken: the strictly
  previous week on Sunday (a week late); a review window from run to run instead of the ISO week (a second week
  rule beside `WeeklyR.weekStart`); moving the run time (the task fixes Sunday 20:00); adding exit time to `ClosedPositions` (outside the task's paths). Undo:
  `WeeklyReviewJob.message`, `TradeQueryStore.closedTradesR`.
- **SB-603** — Order and wiring of `/journal`. Choices: (1) the reply shows the last 10 entries of `JournalStore`
  (the 10 latest openings) newest first, so the latest trade is on top of the chat message; (2) the old 8-argument
  `SignalBotTelegramBot` constructor stays and builds a bot without a journal (`/journal` is then ignored like any
  unknown text), so existing tests compile unchanged; `TelegramConfig` uses the new 9-argument one; (3) a store
  failure replies like `/portfolio`: `SourceFailureException` shows its message, any other failure only the class
  name. Not taken: oldest first (store order). Undo: `JournalCommand.reply()`.
- AUTO-20261215-9 / issue #400: a backtest position whose shares round to 0 after a split is closed on that day as
  cash in lieu (raw close × exact fractional shares, no sell fee, `BacktestTrade.cashInLieu`); not taken: keep at
  least one share, write off at 0; undo: revert the commit (решено без Aika, summary 2026-12-15)
- AUTO-20261216-1: the adjusted `exit` of a cash-in-lieu `BacktestTrade` is that day's adjusted close (the task named
  only the raw close); a display field, cash and R use the raw close; not taken: the adjusted open, null; undo:
  change the one argument in `Simulation.Run.payOutIfBelowOneShare`.
- AUTO-20261216-4: how to guard incoming Telegram chats without editing the four existing bot tests; chosen: a new
  public 10-argument `SignalBotTelegramBot` constructor (`…, JournalCommand, String allowedChatId`) that ignores every
  chat but `signalbot.telegram.chat-id` (blank = nobody, one WARN with the foreign chat id), used by `TelegramConfig`;
  the 8- and 9-argument constructors become package-private, unguarded, "tests only"; not taken: wait for Aika to
  requeue with `rewrites` (issue #277, option 1) — leaves the security gap open; drop the guard — the bot answers
  anyone; undo: revert the commit (решено без Aika, replaces AUTO-20261211-3 / AUTO-20261207-1)
- **AUTO-20261217-21** — Where is a news item without a headline dropped (Finnhub's mapper turns a missing headline
  into `""`, and `NewsPoller` passed it on as a T2 trigger `"news: "`, a paid Claude call on no content)? Choice:
  `NewsPoller` skips an item whose headline is null or blank, with one WARN naming the symbol, url and time; the
  mapper keeps `""` as a faithful copy of what Finnhub sent. Not taken: wait for Aika to add `rewrites` to
  AUTO-20261217-7 (issue #440, option 1) — leaves the hole open; drop the task. Undo: revert the commit; the check
  can still move into the mapper later (replaces AUTO-20261217-7)
- AUTO-20261217-20: which "exception" alerts the operator that a stop is unchecked? Choice: only a failure of
  `ContextAssembler.snapshot` itself (or a `null` snapshot / `null` last price); an exception later in the exit
  handler or the trailing write keeps the WARN only, because the alert text says "no price from the market feed"
  and would be false there. Not taken: alert on every exception in the loop — misleading text. Undo: move the
  `alertUnchecked` call into the second catch of `SnapshotGuardPoller.poll` (решено без Aika)
- AUTO-20261218-14: which Telegram chat ids start the bot. Choice: only an optionally negative whole number
  (`-?[0-9]+`, untrimmed), checked in `TelegramStartupCheck` when Telegram is enabled. Not taken: also allow a
  `@username` (the incoming-update guard can only compare numbers); leave it (button presses silently dropped).
  Undo: delete the format check in `TelegramStartupCheck` (решено без Aika, analyst proposal 2026-12-18)
- AUTO-20261128-3: how should `SampleStats` handle finite inputs whose mean, std or t would overflow or underflow?
  Choice: refuse with `IllegalArgumentException` a sample whose values differ while one of them is neither 0 nor
  within `[1e-120, 1e120]` in absolute value (`SampleStats.MIN_MAGNITUDE`/`MAX_MAGNITUDE`), plus a post-computation
  safety net on a non-finite mean, std or t (the same contract as for NaN/∞ inputs). The bound is per value so every
  `Bootstrap` resample of an accepted sample is accepted too (review of PR #476: a check on computed figures alone
  could throw half-way through the resample loop). Not taken: scale by the largest absolute value before summing —
  more code, and a resample could still fail at the edges; changing `Bootstrap` — outside the task's paths. Undo:
  delete the magnitude loop and the post-computation check in `SampleStats.of` (решено без Aika)
- AUTO-20261218-13 — what a live SELL of a symbol held on a venue other than US or in a currency other than USD
  does: rejected with the venue and currency in the reason (`LiveDecisionHandler`, SELL branch, after "nothing
  held to sell"), because the SELL checks compare the USD market price with the row's avg entry in its own
  currency. A `null` venue or currency is not rejected (a SELL lowers risk; only a known mismatch blocks it). Not
  taken: price the SELL in the holding's currency through `FxConverter` (a new pricing rule); leave it as is (the
  trade count and the holding period apply by chance). Undo: delete the check (решено без Aika)
- AUTO-20261218-25 — which row the live path uses when a symbol is held on several venues: the US/USD row first,
  then a row whose venue and currency are each US/USD or `null`, and only then the first row (`LiveDecisionHandler.
  findPosition`), so the SELL and BUY venue/currency checks and the SELL quantity no longer depend on the order of
  the portfolio rows. The middle tier keeps a US/USD row ahead of a `US`/`null` one, which the BUY check would
  refuse. Not taken: sum the quantities of all rows (mixes currencies and venues); reject any symbol held twice
  (blocks a legitimate US SELL). Undo: restore the `findFirst` body (решено без Aika)
- **SB-042** — Where should the USD/KZT and EUR/KZT rates come from (today a hand-typed constant)? Choice: the
  National Bank of Kazakhstan's official rates XML (no key, the issuer's own rate, both pairs in one file), read on
  startup and daily after publication; a failed read throws, a rate older than 5 calendar days is stale, and with a
  missing or stale rate no BUY is sized (fail closed, D-001), while bookings and exits keep converting at the last
  good rate whatever its age, while with no rate ever read every trigger is refused as "context unavailable" (no
  fallback); `FxProperties` and `new FxConverter(FxProperties)` stay unchanged (new settings in a new
  `FxSourceProperties`), so existing tests compile untouched; the default source stays `fixed` (today's constants) until production sets
  `FX_SOURCE=nbk` — see `docs/fx-source.md`; implementation queued as four size-S proposals in tech debt SB-042-1
  (port with fixed source, NBK parser, BUY rejection, NBK source), each later one parking if an earlier one is
  not on `main` yet. Facts about the outside services were written without network and are marked "not checked".
  Not taken: KASE (no free API known), aggregators like open.er-api.com (changeable terms; kept as second choice,
  never an automatic fallback), keyed vendors (no keys). Undo: delete `docs/fx-source.md`, and drop the
  AUTO tasks intake made from the tech-debt file (or pick another source there).
- **AUTO-20261129-1** — SB-042 alert text: source `fx`, step 4 checks 'contains `no FX rate read yet`' (решено без Aika, summary 2026-11-28); undo: edit the two lines
- AUTO-20261219-2 — SB-955 / #467: Alpaca daily-bars transport failures propagate as `RestClientException`
  (retried), malformed Alpaca bodies are not retried; the live BUY rejection text is unchanged (решено без Aika,
  summary 2026-12-18); undo: revert
- BT-013: parked on the Maven outage, finished from `claude/bt-013` (решено без Aika, summary 2026-11-29); undo: drop
  the AUTO task. (AUTO-20261130-3: `FeeModelFees`, its test and the BT-013 bullet above had already reached `main`
  unchanged with #455; this run only re-ran the verify and the build.)
- **BT-021** — Details of `HistoryLoader` the task leaves open. Choices: (1) a bar dated today (America/New_York)
  or later is dropped, as `AlpacaPriceHistory` does: with no `end` Alpaca may return the still-open session, and an
  append-only loader would keep that partial bar forever; (2) the chunk's start is the earliest last date over
  **both** series of its symbols (inclusive, so the overlapping bar is fetched; "newer than the last date" is applied
  per series), 2015-01-01 when a symbol lacks either series; (3) a refused bar in either series skips the symbol for
  both series; "refused" means the `DailyBar` constructor threw (the mapper's `SourceFailureException` caused by an
  `IllegalArgumentException`) — a missing or malformed field, bars for an unrequested symbol, or a repeating
  `next_page_token` still throw (D-001); (4) the two Alpaca calls live in a nested bean
  `HistoryLoader.AlpacaRequests` so that `@Retry(name = "alpaca")` applies per request through the proxy (a
  self-call would bypass it); (5) the store is opened (`HistoryStore.atDefaultRoot()`) on the first `load()`, not at
  wiring, so the screener's startup never depends on the data directory; (6) pages ask for `limit=10000`, `sort=asc`.
  Not taken: retrying the whole load (one flaky request would restart thousands); skipping any malformed symbol
  (hides a broken answer). Undo: `HistoryLoader.fetch` / `AlpacaBarsQuery.MultiSymbol`.
- SB-104: parked on the Maven outage, finished from `claude/sb-104` (решено без Aika, summary 2026-11-29); undo: drop
  the AUTO task. (AUTO-20261130-6: the branch's `FeeModelEdgeTest` and report were already on `main` unchanged via
  SB-808 #457, so only the verify run and the report's result line were added.)
- **BT-023** — Details of the `screen` CLI dispatch the task leaves open. Choices: (1) an argument starting with
  `--` is Spring's own option syntax (a property override such as `--screen.max-price=100`, bound by Spring) and is
  not a command, so such an override keeps running the screener as before; (2) `history-load` takes no further
  word — extra words are a usage error; (3) the usage goes to stderr and the exit code is 2 (`Commands.USAGE_ERROR`),
  carried out through `ScreenRunner implements ExitCodeGenerator`, which `SpringApplication.exit` in
  `ScreenApplication.main` already reads; (4) a failing load is not caught: the exception ends the run (D-001);
  (5) the summary is one line of counts plus one `SKIPPED <symbol> <reason>` line per skipped symbol; (6) the
  screener-only constructors of `ScreenRunner` stay (existing tests use them) and fail `history-load` with
  `IllegalStateException`; Spring uses the new constructor taking `HistoryLoader`; (7) no `RiskLimits` properties
  exist (`RiskLimits.defaults()`), so only `FxProperties` and `PaperWalletProperties` are enabled. Not taken:
  exit code 1 (indistinguishable from a crash); a CLI-parsing library (new dependency). Undo: `Commands.dispatch`.
- **AUTO-20261130-5** — BT-019: parked on the Maven outage, finished from `claude/bt-019` (решено без Aika, summary
  2026-11-29); undo: drop the AUTO task. At this run `HistoryStore` and `HistoryStoreTest` were already on `main`,
  byte-identical to `claude/bt-019`, and the BT-019 bullet above was already present, so nothing was copied; this
  run only verified them with Gradle (16 tests green).
- **AUTO-20261130-7** — SB-105: parked on the Maven outage, finished from `claude/sb-105` (решено без Aika,
  summary 2026-11-29); undo: drop the AUTO task. The test and report from the branch were already on `main`
  (identical, brought in by the intake commit 490c89e7); this run only compiled and ran them (28 tests, green).
- **AUTO-20261219-14** — where a bar with a zero open, high, low or close is refused: (a) in `HistoryLoader`, as
  a refused bar inside the window (the symbol is skipped and listed, D-010 §6) — chosen; (b) in `DailyBar` — not
  taken, it would also change the live path's bars, ATR and the screener; (c) in `PriceScale`/`Simulation` by
  skipping the day — not taken, it hides a data error inside the run. Zero volume stays allowed (a halted day).
  Undo: delete the zero check in `HistoryLoader.fetch`.
- **AUTO-20261130-8** — SB-106: parked on the Maven outage, finished from `claude/sb-106` (решено без Aika, summary
  2026-11-29); undo: drop the AUTO task. At this run `FinnhubMalformedTest` and `reports/SB-106.md` were already on
  `main`, byte-identical to `claude/sb-106`, so nothing was copied; this run only verified them with Gradle (35 tests
  green, no production code changed).
- **AUTO-20261130-9** — SB-107: parked on the Maven outage, finished from `claude/sb-107` (решено без Aika, summary
  2026-11-29); undo: drop the AUTO task. At this run `ExecutionSweeperTest` and `reports/SB-107.md` were already on
  `main`, byte-identical to `claude/sb-107`, so nothing was copied; this run only verified them with Gradle (10 tests
  green, no production code changed).
- **AUTO-20261201-1** — `RunLog.parameters(Map)` (решено без Aika; undo: drop the extra checks). Beyond the
  task's refusals (`|`, `;`, `=`, line break), it also refuses an empty key and a key or value that starts or ends
  with whitespace (`a= 1` and `a=1` would otherwise be two variants of one rule); an empty value is allowed
  (`a=`). Keys sort by `String.compareTo`. `variants` is unchanged.
- **AUTO-20261201-9** — D-004's ≥ 1.5R holds for the ATR stop; with Claude's stop at 1.5 ATR the floor is ≈ 1.33R
  (TrailingFloorTest). In general the lowest trailing exit after activation is `2 − ATR/R` in R (1.6R at 2.5 ATR,
  ≈ 1.67R at 3 ATR) and stays above the stop over the whole band. D-004 and its starting values are unchanged.
- **AUTO-20261220-1** — AUTO-20261219-9 / #502: an unstorable listed symbol (e.g. `AB/C`) is skipped and listed in
  `Summary.skipped()` as `not a storable symbol` before chunking, via the new `HistoryStore.isStorable` (the one
  symbol test, which `requireSymbol` now calls), so no bars are requested for it and the load no longer aborts. Not
  taken: fold it into BT-021's PR #499 (already merged); catch the store's `IllegalArgumentException` per symbol in
  `HistoryLoader` (exception as control flow). Undo: revert the commit (решено без Aika, summary 2026-12-19).
- **AUTO-20261203-8** — the task's expect says `2026-12-03T18:30:00Z` is 2026-12-04 in Almaty, which assumes UTC+6;
  `ZoneId.of("Asia/Almaty")` is UTC+5 all year (tzdata 2024a, as `docs/backlog/README.md` says), so 18:30Z is
  23:30 on 3 December. `PaperWalletClockTest` keeps the intent (the P&L day is the Almaty date of the injected
  clock) and tests the real midnight edge: a SELL at 18:30Z books 2026-12-03, one at 19:00Z books 2026-12-04. No
  code computes the offset by hand. Undo: change the two instants in the test (решено без Aika).
- **AUTO-20261201-23** — What does an add-on BUY (a BUY fill of a symbol whose stored guard already has trailing
  levels) do to the trailing take-profit (D-004 does not say)? Choice: keep the held trailing levels and their state
  (best price, activated) instead of re-arming them from the add-on's fill (`ExecutionService.keepHeldTrailing`,
  logged at INFO); the armed guard's state wins when it tracks the stored levels (fresher best; activation and offset matched
  at the columns' scale 6, as `PositionGuardStore.saveTrailingState(String, TrailingSnapshot)` matches them),
  otherwise the stored one; the stop still follows AUTO-20261201-3 (only up). `position_guards.risk_kzt` becomes held + add-on 1R
  (`null` when either is unknown), as `PaperWalletImpl` sums the BUYs' 1R. A held guard without trailing levels gets
  the add-on's levels, as before. Not taken: re-arm from the add-on's fill as before (an activated trailing exit
  starts over, and the activation `fill + 2R` measured from the kept stop lands far above the price); recompute
  levels from an average entry (a new rule, D-005). Undo: remove the `heldTrailing` branch in `applyFill`.
- AUTO-20261220-12 — what does a BUY keep from a stored guard row when the position store holds no shares of the
  symbol (a row that outlived its position)? Nothing: `ExecutionService.guardsOfHeld` reads the position store before
  the wallet books the BUY and, with no shares (no row, or quantity 0), hands no guards to `StopNeverLowered` and the
  trailing keep, so the BUY arms its own stop, levels and 1R and is not refused against the stale stop. With no
  position store wired, the stored rows are trusted as before (existing add-on tests and wiring without it). Not taken:
  delete the stale row on sight (a write outside the fill's job); refuse the BUY (the stale row is not the operator's
  risk). Undo: make `guardsOfHeld` return `guardStore.findAllGuards()` always.
- AUTO-20261205-5: the "no entry price" text. AUTO-20261205-10 landed first: a BUY without a snapshot `last` is now
  rejected as `no market price (no market data feed)` before the entry-price branch, which is reached only when the
  feed's `last` is zero or negative. As the task allows, that wording is kept and only the portfolio text is extended
  (`no portfolio value to size from: total value is missing or zero, so 1R (1% of total) cannot be computed`); the
  task's "no last price … Claude gave no entry" text would be wrong for the remaining branch. Not taken: rewrite
  `no entry price` anyway (misleading). Undo: none needed; extend the text in `handleBuy` if wanted.

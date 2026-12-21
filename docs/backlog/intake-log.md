# Intake log

Written by `scripts/backlog/backlog.py intake` (GitHub Actions, daily): which proposals entered the queue and why the others wait for Aika.

## 2026-11-27
- accepted: AUTO-20261127-1 ← issue#49#1 «Mark the unused PositionGuardStore.findAll and GuardRow as deprecated»
- accepted: AUTO-20261127-2 ← docs/backlog/tech-debt/2026-11-27-SB-034-2.md#1 «Keep the exit alert when reading the portfolio or submitting the SELL fails»
- left for Aika: docs/backlog/tech-debt/2026-11-27-SB-034-1.md#1 «Do not re-fire an exit whose handler never ran before a restart»: not size S
- accepted: AUTO-20261127-3 ← issue#64#1 «Isolate each price tick's exit/trailing/evaluator steps from one another's failures»
- accepted: AUTO-20261127-4 ← issue#67#1 «Split long verdict messages in TelegramNotifier»
- accepted: AUTO-20261127-5 ← issue#69#1 «Alert the operator when deleting the stored guard fails on a fired exit»
- accepted: AUTO-20261127-6 ← issue#71#1 «Use the New York date for the screener's earnings window»

## 2026-11-28
- accepted: AUTO-20261128-1 ← issue#73#1 «Do not re-arm on restart a stored guard whose exit already fired»
- accepted: AUTO-20261128-2 ← issue#78#1 «Read the portfolio once per nightly review»
- accepted: AUTO-20261128-3 ← issue#85#1 «Refuse non-finite results from finite extreme inputs in SampleStats»

## 2026-11-29
- accepted: AUTO-20261129-1 ← docs/backlog/proposals/2026-11-29-summary.md#1 «Finish SB-042 with the fx source name and a contains check on the no-rate alert»
- left for Aika: issue#90#1 «Bootstrap lower percentile index is one rank low for 0.8/0.9 at round B»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261129-2 ← docs/backlog/tech-debt/2026-11-29-SB-103-1.md#1 «Reject a non-positive reference price in the price-move trigger with a clear error»
- accepted: AUTO-20261129-3 ← docs/backlog/tech-debt/2026-11-29-BT-007-1.md#1 «The screener's bar count lives twice»
- left for Aika: docs/backlog/tech-debt/2026-11-29-BT-032-1.md#1 «Make cloud runs survive flaky Maven Central 404s through the agent proxy»: path scripts/cloud/setup-env.sh is protected, visual, or build/test/contract configuration

## 2026-11-30
- accepted: AUTO-20261130-1 ← docs/backlog/proposals/2026-11-30-summary.md#1 «Finish BT-001 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-2 ← docs/backlog/proposals/2026-11-30-summary.md#2 «Finish BT-010 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-3 ← docs/backlog/proposals/2026-11-30-summary.md#3 «Finish BT-013 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-4 ← docs/backlog/proposals/2026-11-30-summary.md#4 «Finish BT-016 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-5 ← docs/backlog/proposals/2026-11-30-summary.md#5 «Finish BT-019 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-6 ← docs/backlog/proposals/2026-11-30-summary.md#6 «Finish SB-104 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-7 ← docs/backlog/proposals/2026-11-30-summary.md#7 «Finish SB-105 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-8 ← docs/backlog/proposals/2026-11-30-summary.md#8 «Finish SB-106 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-9 ← docs/backlog/proposals/2026-11-30-summary.md#9 «Finish SB-107 from its parked branch once Gradle resolves again»
- accepted: AUTO-20261130-10 ← docs/backlog/proposals/2026-11-30-summary.md#10 «Finish BT-034 from its parked PR once Gradle resolves again»
- left for Aika: issue#121#1 «FeeFunction's names say KZT, but the backtest binds it in USD»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261130-11 ← issue#123#1 «Make LookAheadCheck also catch a peek at whether future bars exist»
- accepted: AUTO-20261130-12 ← issue#129#1 «Find the cut of PointInTimeBars.view by binary search»

## 2026-12-01
- accepted: AUTO-20261201-1 ← issue#135#1 «Give rule parameters one canonical text for the run log»
- accepted: AUTO-20261201-2 ← docs/backlog/tech-debt/2026-12-01-BT-011-1.md#1 «Leave room for the buy fee in BuySizing's cash bound»
- left for Aika: issue#139#1 «RunLog: a huge exponent in a number cell escapes parseAll without its line number»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261201-3 ← docs/backlog/proposals/2026-12-01-analyst.md#1 «An add-on BUY never moves the held position's stop down»
- accepted: AUTO-20261201-4 ← docs/backlog/proposals/2026-12-01-analyst.md#2 «The backtest's daily loss stop uses the live path's daily P&L»
- accepted: AUTO-20261201-5 ← docs/backlog/proposals/2026-12-01-analyst.md#3 «Fix the off-by-one lower rank of Bootstrap's interval»
- accepted: AUTO-20261201-6 ← docs/backlog/proposals/2026-12-01-analyst.md#4 «Refuse a run-log number with a huge exponent, naming its line»
- accepted: AUTO-20261201-7 ← docs/backlog/proposals/2026-12-01-analyst.md#5 «The live risk limits read the injected clock»
- accepted: AUTO-20261201-8 ← docs/backlog/proposals/2026-12-01-analyst.md#6 «Pin that the backtest's earnings blackout equals the live default»
- accepted: AUTO-20261201-9 ← docs/backlog/proposals/2026-12-01-analyst.md#7 «Pin the trailing exit's real floor in R over the whole stop band»
- accepted: AUTO-20261201-10 ← docs/backlog/proposals/2026-12-01-analyst.md#8 «Say in FeeFunction that its amounts are in the account currency»
- accepted: AUTO-20261201-11 ← docs/backlog/proposals/2026-12-01-user.md#1 «A rejected verdict's Telegram message leads with REJECTED, not with the trade»
- accepted: AUTO-20261201-12 ← docs/backlog/proposals/2026-12-01-user.md#2 «Exit alerts and HOLD messages drop the "x0" quantity and the repeated line»
- accepted: AUTO-20261201-13 ← docs/backlog/proposals/2026-12-01-user.md#3 «Risk-limit rejections show the numbers behind them»
- accepted: AUTO-20261201-14 ← docs/backlog/proposals/2026-12-01-user.md#4 «/pnl says what "Realized today" includes and which day it counts»
- accepted: AUTO-20261201-15 ← docs/backlog/proposals/2026-12-01-user.md#5 «/portfolio shows the configured FX rate it values with»
- accepted: AUTO-20261201-16 ← docs/backlog/proposals/2026-12-01-user.md#6 «/portfolio shows each position's unrealized P&L as an amount, not only a percent»
- accepted: AUTO-20261201-17 ← docs/backlog/proposals/2026-12-01-user.md#7 «The fill-price request names the trade and the currency»
- accepted: AUTO-20261201-18 ← docs/backlog/proposals/2026-12-01-user.md#8 «A fill price typed with a decimal comma is accepted»
- accepted: AUTO-20261201-19 ← docs/backlog/proposals/2026-12-01-user.md#9 «The BUY confirmation prompt says the price currency and what 1R means»
- accepted: AUTO-20261201-20 ← docs/backlog/tech-debt/2026-12-01-SB-107-1.md#1 «Inject a Clock into ExecutionService so the sweep edges can be tested to the millisecond»
- accepted: AUTO-20261201-21 ← docs/backlog/tech-debt/2026-12-01-SB-108-1.md#1 «Keep the minus sign of a loss that rounds to 0.00 % in the portfolio message»
- accepted: AUTO-20261201-22 ← issue#154#1 «Show the kept stop in the Telegram prompt of an add-on BUY»
- accepted: AUTO-20261201-23 ← docs/backlog/tech-debt/2026-12-01-AUTO-20261201-3-1.md#1 «Keep an add-on BUY from resetting the held position's trailing state»

## 2026-12-02
- left for Aika: issue#160#1 «RunLog accepts a huge positive scale that `format` then expands»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261202-1 ← issue#167#1 «Make StoreUniverse's date index compact»
- accepted: AUTO-20261202-2 ← issue#168#1 «Record the capped SELL quantity as the execution's fill_quantity»
- accepted: AUTO-20261202-3 ← issue#171#1 «Decide whether a paper BUY may take cash below zero»
- accepted: AUTO-20261202-4 ← docs/backlog/tech-debt/2026-12-02-SB-204-1.md#1 «Refuse a BUY of quantity 0 in the paper wallet before anything is booked»
- accepted: AUTO-20261202-5 ← docs/backlog/tech-debt/2026-12-02-SB-204-2.md#1 «Refuse a BUY of negative quantity in the paper wallet before anything is booked»
- accepted: AUTO-20261202-6 ← docs/backlog/tech-debt/2026-12-02-SB-204-3.md#1 «Refuse a SELL of quantity 0 in the paper wallet before anything is booked»
- left for Aika: docs/backlog/tech-debt/2026-12-02-SB-206-1.md#1 «Decide where a first paper BUY gets its venue and currency»: not size S

## 2026-12-03
- accepted: AUTO-20261203-1 ← docs/backlog/proposals/2026-12-03-summary.md#1 «Write the paper wallet's filled SELL quantity to the execution row after the fill»
- accepted: AUTO-20261203-2 ← docs/backlog/proposals/2026-12-03-summary.md#2 «Show the kept stop in the add-on BUY prompt through one shared stop rule»
- accepted: AUTO-20261203-3 ← docs/backlog/proposals/2026-12-03-analyst.md#1 «PENDING executions count against the daily trade limit, the open-position limit and the cash»
- accepted: AUTO-20261203-4 ← docs/backlog/proposals/2026-12-03-analyst.md#2 «A fill at a price of zero or below is refused before anything is booked»
- accepted: AUTO-20261203-5 ← docs/backlog/proposals/2026-12-03-analyst.md#3 «The earnings trigger uses New York's date and does not ask Claude about a symbol it may not buy»
- accepted: AUTO-20261203-6 ← docs/backlog/proposals/2026-12-03-analyst.md#4 «FX rates and paper-wallet costs are checked at startup»
- accepted: AUTO-20261203-7 ← docs/backlog/proposals/2026-12-03-analyst.md#5 «A loss-cutting SELL is not blocked by the daily trade count»
- accepted: AUTO-20261203-8 ← docs/backlog/proposals/2026-12-03-analyst.md#6 «The paper wallet reads the injected clock»
- accepted: AUTO-20261203-9 ← docs/backlog/proposals/2026-12-03-analyst.md#7 «Pin that `portfolio.source=private` without the private module fails at startup»
- accepted: AUTO-20261203-10 ← docs/backlog/proposals/2026-12-03-analyst.md#8 «A build-time check that no adapter can place an order»

## 2026-12-04
- accepted: AUTO-20261204-1 ← docs/backlog/proposals/2026-12-04-user.md#1 «The reply to Executed says what the paper wallet booked»
- accepted: AUTO-20261204-2 ← docs/backlog/proposals/2026-12-04-user.md#2 «A BUY rejected by its size shows the numbers behind it»
- accepted: AUTO-20261204-3 ← docs/backlog/proposals/2026-12-04-user.md#3 «/pnl shows the tax accrued so far»
- accepted: AUTO-20261204-4 ← docs/backlog/proposals/2026-12-04-user.md#4 «Say in README and in PaperWalletImpl what one paper fill books»
- accepted: AUTO-20261204-5 ← docs/backlog/proposals/2026-12-04-user.md#5 «The BUY prompt says when the size is below Claude's quantity»

## 2026-12-05
- accepted: AUTO-20261205-1 ← docs/backlog/proposals/2026-12-05-user.md#1 «The nightly review's average slippage counts a SELL's slippage with the right sign»
- accepted: AUTO-20261205-2 ← docs/backlog/proposals/2026-12-05-user.md#2 «An exit alert says in words which level was hit»
- accepted: AUTO-20261205-3 ← docs/backlog/proposals/2026-12-05-user.md#3 «A REJECTED message names the trigger that woke the bot»
- accepted: AUTO-20261205-4 ← docs/backlog/proposals/2026-12-05-user.md#4 «No rejection or alert ever says "(null)"»
- accepted: AUTO-20261205-5 ← docs/backlog/proposals/2026-12-05-user.md#5 «A BUY rejected before sizing says what was missing»
- accepted: AUTO-20261205-6 ← docs/backlog/proposals/2026-12-05-user.md#6 «ATR and stop rejections show the numbers behind them»
- accepted: AUTO-20261205-7 ← docs/backlog/proposals/2026-12-05-user.md#7 «The earnings-blackout rejection says what it blocks and until when»
- accepted: AUTO-20261205-8 ← docs/backlog/proposals/2026-12-05-user.md#8 «The BUY prompt says how the trade will exit»
- accepted: AUTO-20261205-9 ← docs/backlog/proposals/2026-12-05-user.md#9 «README: how to read a signal message»
- accepted: AUTO-20261205-10 ← docs/backlog/proposals/2026-12-05-analyst.md#1 «A BUY without a market price is REJECTED, never priced at the model's entry»
- accepted: AUTO-20261205-11 ← docs/backlog/proposals/2026-12-05-analyst.md#2 «A partial SELL keeps the stop on the shares still held»
- accepted: AUTO-20261205-12 ← docs/backlog/proposals/2026-12-05-analyst.md#3 «An AUTO execution that never gets a price expires at the timeout»
- accepted: AUTO-20261205-13 ← docs/backlog/proposals/2026-12-05-analyst.md#4 «A SELL of a symbol not held is REJECTED before it is submitted»
- accepted: AUTO-20261205-14 ← docs/backlog/proposals/2026-12-05-analyst.md#5 «A gain-taking SELL's holding check uses the market price, not the model's»
- accepted: AUTO-20261205-15 ← docs/backlog/proposals/2026-12-05-analyst.md#6 «Autonomous mode refuses to start without the market data feed»
- accepted: AUTO-20261205-16 ← docs/backlog/proposals/2026-12-05-analyst.md#7 «AUTO does not fill a BUY while the US market is closed»
- accepted: AUTO-20261205-17 ← docs/backlog/proposals/2026-12-05-analyst.md#8 «A BUY filled at or below its stop is refused»

## 2026-12-06
- accepted: AUTO-20261206-1 ← docs/backlog/proposals/2026-12-06-user.md#1 «/portfolio shows each position's stop and since when it is held»
- accepted: AUTO-20261206-2 ← docs/backlog/proposals/2026-12-06-user.md#2 «/pnl shows how much room is left today under the daily loss stop and the trade limit»
- accepted: AUTO-20261206-3 ← docs/backlog/proposals/2026-12-06-user.md#3 «A typed fill price far from the prompt's reference price is refused»
- accepted: AUTO-20261206-4 ← docs/backlog/proposals/2026-12-06-user.md#4 «A typed fill price with an exponent or more than six decimals is refused»
- accepted: AUTO-20261206-5 ← docs/backlog/proposals/2026-12-06-user.md#5 «/pnl shows the change since the starting cash»
- accepted: AUTO-20261206-6 ← docs/backlog/proposals/2026-12-06-user.md#6 «/portfolio still shows the cash when a price is unavailable»
- accepted: AUTO-20261206-7 ← docs/backlog/proposals/2026-12-06-user.md#7 «/portfolio says when positions are valued at their entry price for lack of a market data feed»
- accepted: AUTO-20261206-8 ← docs/backlog/proposals/2026-12-06-analyst.md#1 «A model number with a huge exponent is refused before it reaches the live path»
- accepted: AUTO-20261206-9 ← docs/backlog/proposals/2026-12-06-analyst.md#2 «A BUY fill that would risk more than the 2 % hard cap is refused»
- accepted: AUTO-20261206-10 ← docs/backlog/proposals/2026-12-06-analyst.md#3 «A position sold in parts counts as one trade in the expectancy»
- accepted: AUTO-20261206-11 ← docs/backlog/proposals/2026-12-06-analyst.md#4 «Autonomous mode refuses to start unless the portfolio source is paper»
- accepted: AUTO-20261206-12 ← docs/backlog/proposals/2026-12-06-analyst.md#5 «AUTO mode refuses an auto-fill delay longer than the confirmation timeout»
- accepted: AUTO-20261206-13 ← docs/backlog/proposals/2026-12-06-analyst.md#6 «A model SELL is whole shares»
- accepted: AUTO-20261206-14 ← docs/backlog/proposals/2026-12-06-analyst.md#7 «The price-move trigger refuses a zero, negative or missing threshold or window»
- accepted: AUTO-20261206-15 ← docs/backlog/proposals/2026-12-06-analyst.md#8 «A negative earnings blackout fails at startup instead of switching it off»
- accepted: AUTO-20261206-16 ← docs/backlog/proposals/2026-12-06-analyst.md#9 «Pin README's "defaults are off" against application.yml»
- accepted: AUTO-20261206-17 ← docs/backlog/proposals/2026-12-06-analyst.md#10 «A check that every external call has a retry and a circuit breaker»

## 2026-12-07
- accepted: AUTO-20261207-1 ← docs/backlog/proposals/2026-12-07-user.md#1 «The bot answers only the configured chat»
- accepted: AUTO-20261207-2 ← docs/backlog/proposals/2026-12-07-user.md#2 «Commands still work while the bot waits for a fill price»
- accepted: AUTO-20261207-3 ← docs/backlog/proposals/2026-12-07-user.md#3 «/portfolio and /pnl say so when they fail for any reason, not only a feed failure»
- accepted: AUTO-20261207-4 ← docs/backlog/proposals/2026-12-07-user.md#4 «A nightly review that cannot be built is reported, not lost»
- accepted: AUTO-20261207-5 ← docs/backlog/proposals/2026-12-07-user.md#5 «The operator hears when an execution expires or is auto-filled»
- accepted: AUTO-20261207-6 ← docs/backlog/proposals/2026-12-07-user.md#6 «The prompt shows its execution number and when it expires»
- accepted: AUTO-20261207-7 ← docs/backlog/proposals/2026-12-07-user.md#7 «/help and /start list the commands and how to confirm a trade»
- accepted: AUTO-20261207-8 ← docs/backlog/proposals/2026-12-07-user.md#8 «Pressing Executed on a second prompt says the first one no longer waits for a price»
- accepted: AUTO-20261207-9 ← docs/backlog/proposals/2026-12-07-user.md#9 «"Fill failed" never says "null"»
- accepted: AUTO-20261207-10 ← docs/backlog/proposals/2026-12-07-user.md#10 «A HOLD message says there is nothing to confirm and what triggered it»
- accepted: AUTO-20261207-11 ← docs/backlog/proposals/2026-12-07-user.md#11 «The nightly review's trade lines show the currency, the R result, and no "realized 0" on a BUY»
- accepted: AUTO-20261207-12 ← docs/backlog/proposals/2026-12-07-user.md#12 «The nightly summary rounds its tenge amounts and says P&L is gross»
- accepted: AUTO-20261207-13 ← docs/backlog/proposals/2026-12-07-user.md#13 «The nightly review's latency line says what it measures and shows nothing when there were no fills»
- accepted: AUTO-20261207-14 ← docs/backlog/proposals/2026-12-07-user.md#14 «A model SELL's prompt says it is Claude's SELL and what Skipped means»
- accepted: AUTO-20261207-15 ← docs/backlog/proposals/2026-12-07-user.md#15 «README: how the operator confirms a trade»

## 2026-12-08
- accepted: AUTO-20261208-1 ← docs/backlog/proposals/2026-12-08-user.md#1 «README's risk-limit list says what each limit counts»
- accepted: AUTO-20261208-2 ← docs/backlog/proposals/2026-12-08-user.md#2 «/trades lists today's paper trades»
- accepted: AUTO-20261208-3 ← docs/backlog/proposals/2026-12-08-user.md#3 «The paper wallet says at startup when the configured starting cash is not applied»
- accepted: AUTO-20261208-4 ← docs/backlog/proposals/2026-12-08-user.md#4 «/portfolio shows a price with at most four decimals»

## 2026-12-09
- accepted: AUTO-20261209-1 ← docs/backlog/proposals/2026-12-02-analyst.md#6 «README states the holding period and the trade count as the code applies them»
- accepted: AUTO-20261209-2 ← docs/backlog/proposals/2026-12-02-user.md#3 «"NO VERDICT" never says "(null)"»
- accepted: AUTO-20261209-3 ← docs/backlog/proposals/2026-12-02-user.md#7 «README says that the 1R shown and used for results is the risk actually taken»
- accepted: AUTO-20261209-4 ← docs/backlog/proposals/2026-12-02-user.md#8 «A SELL is submitted for no more than the quantity held»
- accepted: AUTO-20261209-5 ← docs/backlog/proposals/2026-12-03-user.md#9 «Replies about an execution start with its number»
- accepted: AUTO-20261209-6 ← docs/backlog/proposals/2026-12-04-analyst.md#7 «Pin the 10-symbol watchlist cap»
- accepted: AUTO-20261209-7 ← docs/backlog/proposals/2026-12-07-analyst.md#3 «A debounced earnings trigger is tried again on the next poll»
- accepted: AUTO-20261209-8 ← docs/backlog/proposals/2026-12-07-analyst.md#6 «The earnings poll runs at a stated New York time»
- accepted: AUTO-20261209-9 ← docs/backlog/proposals/2026-12-07-analyst.md#7 «README says the earnings blackout is on and the price stream is IEX»
- accepted: AUTO-20261209-10 ← docs/backlog/proposals/2026-12-07-analyst.md#8 «Say that `signalbot.paper.fill-delay-seconds` is not read»
- accepted: AUTO-20261209-11 ← docs/backlog/proposals/2026-12-08-analyst.md#1 «An earnings trigger swallowed by the debouncer fires again on the next poll»
- accepted: AUTO-20261209-12 ← docs/backlog/proposals/2026-12-08-analyst.md#2 «Autonomous mode refuses to start when the earnings blackout is on but there is no earnings calendar»
- accepted: AUTO-20261209-13 ← docs/backlog/proposals/2026-12-08-analyst.md#3 «Pin what a BUY stopped out exactly at its stop records in R»
- accepted: AUTO-20261209-14 ← docs/backlog/proposals/2026-12-08-analyst.md#4 «README's risk limits say how the code applies them, and that the earnings blackout is on»
- accepted: AUTO-20261209-15 ← docs/backlog/proposals/2026-12-08-analyst.md#5 «Pin the risk limits' defaults to the numbers README promises»
- accepted: AUTO-20261209-16 ← docs/backlog/proposals/2026-12-08-analyst.md#6 «RiskLimits refuses impossible values for the other five limits»
- left for Aika: docs/backlog/proposals/2026-12-02-analyst.md#1 «A partial SELL keeps the stop on the shares still held»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-analyst.md#2 «A gain-taking SELL's holding check uses the market price, not the model's»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-analyst.md#3 «Autonomous mode refuses to start without the market data feed»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-analyst.md#4 «An AUTO execution that never gets a price expires at the timeout»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-analyst.md#5 «A SELL of a symbol not held is REJECTED before it is submitted»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-user.md#1 «The nightly review's average slippage counts a SELL's slippage with the right sign»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-user.md#2 «A BUY rejected before sizing says what was missing»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-user.md#4 «A model SELL's prompt says it is Claude's SELL and what Skipped means»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-user.md#5 «The nightly review's trade lines show the currency, the R result, and no "realized 0" on a BUY»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-02-user.md#6 «The nightly summary rounds its tenge amounts and says P&L is gross»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#1 «The bot answers only the configured chat»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#2 «Commands still work while the bot waits for a fill price»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#3 «The operator hears when an execution expires or is auto-filled»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#4 «The prompt shows its execution number and when it expires»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#5 «Pressing Executed on a second prompt says the first one no longer waits for a price»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#6 «"Fill failed" never says "null"»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#7 «A HOLD message says there is nothing to confirm and what triggered it»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#8 «/help and /start list the commands and how to confirm a trade»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-03-user.md#10 «README: how the operator confirms a trade»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-04-analyst.md#1 «Autonomous mode refuses to start unless the portfolio source is paper»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-04-analyst.md#2 «AUTO mode refuses an auto-fill delay longer than the confirmation timeout»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-04-analyst.md#3 «A model SELL is whole shares»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-04-analyst.md#4 «The price-move trigger refuses a zero, negative or missing threshold or window»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-04-analyst.md#5 «A negative earnings blackout fails at startup instead of switching it off»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-04-analyst.md#6 «Pin README's "defaults are off" against application.yml»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-04-analyst.md#8 «A check that every external call has a retry and a circuit breaker»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-07-analyst.md#1 «The bot answers only the configured chat»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-07-analyst.md#2 «Commands still work while the bot waits for a fill price»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-07-analyst.md#4 «The operator hears when an execution expires or is auto-filled»: same title as a queued task
- left for Aika: docs/backlog/proposals/2026-12-07-analyst.md#5 «Pin the 10-symbol watchlist cap»: same title as a queued task
- accepted: AUTO-20261209-17 ← issue#203#1 «Pin ExecutionStore.setFillQuantity's SQL with a Testcontainers test»
- left for Aika: issue#207#1 «Read PENDING executions before assembling the decision context»: description empty or longer than ~1500 tokens
- left for Aika: issue#206#1 «AUTO sweeper expires a PENDING row whose fill keeps returning NO_PRICE»: description empty or longer than ~1500 tokens
- left for Aika: docs/backlog/tech-debt/2026-12-09-AUTO-20261203-3-1.md#1 «Stop the path gate reading a method call named pending as a skipped test»: path scripts/backlog/backlog.py is protected, visual, or build/test/contract configuration; path scripts/backlog/test_backlog_skip_markers.py is protected, visual, or build/test/contract configuration
- accepted: AUTO-20261209-18 ← docs/backlog/proposals/2026-12-09-analyst.md#1 «A BUY or model SELL is REJECTED while the same symbol has a PENDING execution of the same action»
- accepted: AUTO-20261209-19 ← docs/backlog/proposals/2026-12-09-analyst.md#2 «An add-on BUY filled at or below the held position's kept stop is refused»
- accepted: AUTO-20261209-20 ← docs/backlog/proposals/2026-12-09-analyst.md#3 «Price and news triggers do not ask Claude about a symbol that is not held and is inside its earnings blackout»
- accepted: AUTO-20261209-21 ← docs/backlog/proposals/2026-12-09-analyst.md#4 «Pin the backtest's earnings blackout to the live setting»
- accepted: AUTO-20261209-22 ← docs/backlog/proposals/2026-12-09-analyst.md#5 «Pin that the earnings trigger skips only symbols the blackout would reject»
- accepted: AUTO-20261209-23 ← docs/backlog/proposals/2026-12-09-user.md#1 «Before a trade's confirm prompt, the operator gets Claude's reason»
- accepted: AUTO-20261209-24 ← docs/backlog/proposals/2026-12-09-user.md#2 «A BUY rejected after sizing says it was sized and what Claude proposed»
- accepted: AUTO-20261209-25 ← docs/backlog/proposals/2026-12-09-user.md#3 «/portfolio lists the executions still waiting for confirmation»
- accepted: AUTO-20261209-26 ← docs/backlog/proposals/2026-12-09-user.md#4 «/portfolio says what the numbers in a position line are»
- accepted: AUTO-20261209-27 ← docs/backlog/proposals/2026-12-09-user.md#5 «The nightly "Trades in R" block says what R and E are»
- accepted: AUTO-20261209-28 ← issue#216#1 «Never wrap a message-less cause as "…: null" in a source or decision failure»
- accepted: AUTO-20261209-29 ← issue#219#1 «Decide a SELL's "realises a gain" from the market price, not the model's entry»

## 2026-12-10
- accepted: AUTO-20261210-1 ← issue#225#1 «Reject a file-portfolio position without avgEntryPrice instead of throwing on its SELL»
- accepted: AUTO-20261210-2 ← issue#227#1 «Document that autonomous mode also requires ALPACA_ENABLED=true»
- accepted: AUTO-20261210-3 ← issue#229#1 «Give the Alpaca and Finnhub REST clients connect and read timeouts»
- accepted: AUTO-20261210-4 ← issue#230#1 «Refuse an add-on BUY filled at or below the held position's kept stop»
- left for Aika: issue#235#1 «TradeQueryStore's closed-position query has no DB-level test»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261210-5 ← issue#236#1 «Name every autonomous startup requirement in the application.yml comment»
- accepted: AUTO-20261210-6 ← docs/backlog/proposals/2026-12-10-analyst.md#1 «In AUTO, a protective exit SELL without a price is not expired at the timeout»
- accepted: AUTO-20261210-7 ← docs/backlog/proposals/2026-12-10-analyst.md#2 «A failure after Claude's verdict reaches the operator instead of escaping the handler»
- accepted: AUTO-20261210-8 ← docs/backlog/proposals/2026-12-10-analyst.md#3 «A BUY execution without a stop is refused at the fill»
- accepted: AUTO-20261210-9 ← docs/backlog/proposals/2026-12-10-analyst.md#4 «The fill's hard-cap check reads the configured risk limits, not RiskLimits.defaults()»
- accepted: AUTO-20261210-10 ← docs/backlog/proposals/2026-12-10-analyst.md#5 «Pin TradeQueryStore's closed positions against PostgreSQL»
- accepted: AUTO-20261210-11 ← issue#243#1 «The dispatch debouncer refuses a zero, negative or missing window»
- accepted: AUTO-20261210-12 ← docs/backlog/proposals/2026-12-10-user.md#1 «NO VERDICT for a malformed Claude reply says what was wrong, not Jackson's internals»
- accepted: AUTO-20261210-13 ← docs/backlog/proposals/2026-12-10-user.md#2 «The verdict line never prints a number in exponent form»
- accepted: AUTO-20261210-14 ← docs/backlog/proposals/2026-12-10-user.md#3 «A trade-count or open-positions REJECTED names the executions still waiting that it counted»
- accepted: AUTO-20261210-15 ← docs/backlog/proposals/2026-12-10-user.md#4 «A BUY fill refused at the hard cap says the highest fill price this size accepts»
- accepted: AUTO-20261210-16 ← docs/backlog/proposals/2026-12-10-user.md#5 «A BUY prompt whose stop was replaced says why Claude's stop was not taken»
- accepted: AUTO-20261210-17 ← docs/backlog/proposals/2026-12-10-user.md#6 «README says which "day" the per-day limits count and when it starts»
- accepted: AUTO-20261210-18 ← docs/backlog/proposals/2026-12-10-user.md#7 «Say that a verdict's own 15-minute expiry is not enforced»
- accepted: AUTO-20261210-19 ← issue#248#1 «Reply when a fill-price answer or a FILL/SKIP button fails, instead of staying silent»

## 2026-12-11
- left for Aika: issue#255#1 «Intake queues proposals that an earlier AUTO task already covered»: path scripts/backlog/ is protected, visual, or build/test/contract configuration; path docs/backlog/QUEUE.md is protected, visual, or build/test/contract configuration; description empty or longer than ~1500 tokens
- accepted: AUTO-20261211-1 ← issue#258#1 «Make the autonomous-mode docs list every startup check»
- accepted: AUTO-20261211-2 ← issue#259#1 «Finnhub beans are created exactly when FinnhubProperties.enabled is true»
- accepted: AUTO-20261211-3 ← docs/backlog/proposals/2026-12-11-summary.md#1 «Open the PR for the finished chat guard from branch claude/auto-20261207-1»
- left for Aika: issue#262#1 «Message-less exception of an anonymous class is described as an empty string»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261211-4 ← docs/backlog/tech-debt/2026-12-11-AUTO-20261209-28-1.md#1 «Keep the "message, else class name" failure-text rule in one helper»
- accepted: AUTO-20261211-5 ← issue#267#1 «Reject a file-portfolio position with a missing or unknown venue or priceCurrency as a source failure»
- left for Aika: issue#268#1 «Reject a blank positions[] entry in the portfolio file as a source failure»: description empty or longer than ~1500 tokens
- left for Aika: issue#272#1 «A PENDING row whose confirmation prompt failed is left behind without a prompt»: description empty or longer than ~1500 tokens
- left for Aika: docs/backlog/tech-debt/2026-12-11-AUTO-20261210-7-1.md#1 «Stop the skip-marker check from flagging a call to a method named pending»: path scripts/backlog/backlog.py is protected, visual, or build/test/contract configuration; path scripts/backlog/test_skip_markers.py is protected, visual, or build/test/contract configuration
- left for Aika: issue#275#1 «NO VERDICT text for a malformed multi-line Claude reply is still multi-line»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261211-6 ← issue#279#1 «Log unhandled Telegram update failures with the stack trace»
- accepted: AUTO-20261211-7 ← docs/backlog/proposals/2026-12-11-analyst.md#1 «A BUY is REJECTED while the same symbol has a PENDING protective exit»
- accepted: AUTO-20261211-8 ← docs/backlog/proposals/2026-12-11-analyst.md#2 «The operator hears once when an AUTO protective exit is kept PENDING for lack of a price»
- accepted: AUTO-20261211-9 ← docs/backlog/proposals/2026-12-11-analyst.md#3 «The `execution.timeout` comment says what AUTO does at the timeout»
- accepted: AUTO-20261211-10 ← docs/backlog/proposals/2026-12-11-user.md#1 «/pnl under a file or private portfolio source says which numbers come from where»
- accepted: AUTO-20261211-11 ← docs/backlog/proposals/2026-12-11-user.md#2 «A position whose price or value is unknown shows "n/a", not 0»
- accepted: AUTO-20261211-12 ← docs/backlog/proposals/2026-12-11-user.md#3 «The fill-price question says "per share, in the prompt's currency" and what "ok" books»
- accepted: AUTO-20261211-13 ← docs/backlog/proposals/2026-12-11-user.md#4 «A fill price typed on a Russian keyboard is understood: "187,5" and "ок"»
- accepted: AUTO-20261211-14 ← docs/backlog/proposals/2026-12-11-user.md#5 «Pin that a changed FX rate moves cash but not realized P&L»
- accepted: AUTO-20261211-15 ← issue#284#1 «Reject an empty positions entry in the file portfolio as a source failure»
- accepted: AUTO-20261211-16 ← docs/backlog/tech-debt/2026-12-11-AUTO-20261211-5-1.md#1 «Reject an unknown currency key in the file-portfolio fxRates as a source failure»
- accepted: AUTO-20261211-17 ← issue#287#1 «A BUY already PENDING when a protective exit fires must not arm a lower stop at fill»
- left for Aika: issue#288#1 «A protective exit fired between `pending()` and `submit` does not stop a BUY»: description empty or longer than ~1500 tokens
- left for Aika: issue#292#1 «Reject an empty or unknown-currency cash entry in the file account as a source failure»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261211-18 ← issue#294#1 «Reject an empty fxRates value in the file portfolio as a source failure»

## 2026-12-12
- accepted: AUTO-20261212-1 ← issue#296#1 «Keep a fired exit's level guarding until its EXIT SELL row exists»
- accepted: AUTO-20261212-2 ← docs/backlog/proposals/2026-12-12-summary.md#1 «Record AUTO-20261210-4 as done by #257 and leave PR #265 unmerged»
- accepted: AUTO-20261212-3 ← docs/backlog/proposals/2026-12-12-summary.md#2 «Record AUTO-20261209-29 as already fixed by #222»
- left for Aika: issue#304#1 «Make CLAUDE.md stop saying there are only two Testcontainers tests»: path CLAUDE.md is protected, visual, or build/test/contract configuration
- left for Aika: issue#311#1 «A zero-priced tick becomes the T1 reference and makes later ticks throw»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261212-4 ← docs/backlog/tech-debt/2026-12-12-SB-221-1.md#1 «Keep the news `since` mark per symbol and do not advance it for a symbol whose poll failed»
- left for Aika: docs/backlog/tech-debt/2026-12-12-SB-222-1.md#1 «Stop the skip check from flagging Java calls to a method named pending»: path scripts/backlog/backlog.py is protected, visual, or build/test/contract configuration; path scripts/backlog/test_backlog.py is protected, visual, or build/test/contract configuration
- accepted: AUTO-20261212-5 ← docs/backlog/proposals/2026-12-12-analyst.md#1 «Two verdicts handled at the same time cannot both pass the trade, position and cash limits»
- accepted: AUTO-20261212-6 ← docs/backlog/proposals/2026-12-12-analyst.md#2 «A BUY confirmed after the daily loss stop was hit is refused at the fill»
- accepted: AUTO-20261212-7 ← docs/backlog/proposals/2026-12-12-analyst.md#3 «In AUTO, a fill the service refuses reaches the operator»
- accepted: AUTO-20261212-8 ← docs/backlog/proposals/2026-12-12-analyst.md#4 «A file-portfolio position without a symbol or a positive quantity, or listed twice, is a source failure»
- accepted: AUTO-20261212-9 ← docs/backlog/proposals/2026-12-12-analyst.md#5 «A test keeps README's migration table in step with the Flyway folder»
- left for Aika: issue#319#1 «Dedupe the cash-currency source-failure fix: issue #292 vs SB-224-1»: path docs/backlog/QUEUE.md is protected, visual, or build/test/contract configuration
- accepted: AUTO-20261212-10 ← docs/backlog/tech-debt/2026-12-12-SB-224-1.md#1 «Fail the cash source on an unknown or missing cash currency»
- accepted: AUTO-20261212-11 ← docs/backlog/proposals/2026-12-12-user.md#1 «A failure after Claude's verdict says what the verdict was and that nothing was submitted»
- accepted: AUTO-20261212-12 ← docs/backlog/proposals/2026-12-12-user.md#2 «An exit alert whose SELL prompt cannot follow says so»
- accepted: AUTO-20261212-13 ← docs/backlog/proposals/2026-12-12-user.md#3 «A fill refused by a risk rule says "Refused" and that the trade is closed, not "Fill failed"»
- accepted: AUTO-20261212-14 ← docs/backlog/proposals/2026-12-12-user.md#4 «A verdict Claude gave no reason for says so instead of an empty line»
- accepted: AUTO-20261212-15 ← docs/backlog/proposals/2026-12-12-user.md#5 «/portfolio and /pnl also answer when Telegram sends them as "/portfolio@BotName" or in capitals»
- accepted: AUTO-20261212-16 ← docs/backlog/tech-debt/2026-12-12-SB-226-1.md#1 «Make the even-sample latency median overflow-safe»
- left for Aika: docs/backlog/tech-debt/2026-12-12-AUTO-20261212-11-1.md#1 «Stop the skip-marker gate from flagging a call to a method named `pending`»: path scripts/backlog/backlog.py is protected, visual, or build/test/contract configuration; path scripts/backlog/test_backlog.py is protected, visual, or build/test/contract configuration

## 2026-12-13
- left for Aika: issue#329#1 «The exit no-prompt alert says the guard will not fire again even when deleting the stored guard failed»: description empty or longer than ~1500 tokens
- left for Aika: issue#345#1 «Pin LF line endings for golden test files»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261213-1 ← docs/backlog/proposals/2026-12-13-analyst.md#1 «A BUY is not filled at a last trade older than 15 minutes»
- accepted: AUTO-20261213-2 ← docs/backlog/proposals/2026-12-13-analyst.md#2 «A skipped or expired protective exit says the shares are now held without a stop»
- accepted: AUTO-20261213-3 ← docs/backlog/proposals/2026-12-13-analyst.md#3 «The fill's new T1 reference price is not lost to a price tick handled at the same moment»
- accepted: AUTO-20261213-4 ← issue#349#1 «Stop retrying Alpaca responses that fail to parse»
- accepted: AUTO-20261213-5 ← docs/backlog/proposals/2026-12-13-user.md#1 «The nightly review keeps the computed day numbers after Claude's written review»
- accepted: AUTO-20261213-6 ← docs/backlog/proposals/2026-12-13-user.md#2 «No fill falls between two nightly reviews: the review runs after the Almaty day it reports»
- accepted: AUTO-20261213-7 ← docs/backlog/proposals/2026-12-13-user.md#3 «The nightly review counts refused and failed fills, not only filled, expired and skipped»
- accepted: AUTO-20261213-8 ← docs/backlog/proposals/2026-12-13-user.md#4 «The nightly review says so when Claude's written review is missing»
- accepted: AUTO-20261213-9 ← docs/backlog/proposals/2026-12-13-user.md#5 «/pnl still shows today's realized P&L when a market price is unavailable»
- accepted: AUTO-20261213-10 ← docs/backlog/proposals/2026-12-13-user.md#6 «Under a file or private portfolio, the nightly review names its source and does not flag real holdings as unguarded»
- accepted: AUTO-20261213-11 ← docs/backlog/tech-debt/2026-12-13-SB-302-1.md#1 «Do not retry Alpaca calls on a malformed body (SourceFailureException)»
- accepted: AUTO-20261213-12 ← issue#357#1 «Name the reviewed day in the nightly review's realized P&L line instead of "today"»

## 2026-12-14
- accepted: AUTO-20261214-1 ← docs/backlog/proposals/2026-12-14-summary.md#1 «Say "held without a stop" on a skipped protective exit through an ExecutionResult note»
- accepted: AUTO-20261214-2 ← docs/backlog/tech-debt/2026-12-14-SB-307-1.md#1 «Do not fire two NEWS triggers for the same Finnhub news item»
- accepted: AUTO-20261214-3 ← docs/backlog/tech-debt/2026-12-14-SB-308-1.md#1 «Decide how Finnhub earnings dates with a time part are read»
- accepted: AUTO-20261214-4 ← issue#366#1 «Pin that ScreenRunner Finnhub HTTP errors never carry the token»
- accepted: AUTO-20261214-5 ← issue#372#1 «Make TickerCikMapper reject trailing content and duplicate JSON keys»
- accepted: AUTO-20261214-6 ← issue#373#1 «Accept valueOwnedFollowingTransaction in Form4Parser when sharesOwnedFollowingTransaction is absent»
- accepted: AUTO-20261214-7 ← issue#375#1 «Accept a textual cik_str longer than 10 characters only because of leading zeros»
- accepted: AUTO-20261214-8 ← issue#377#1 «Decide how a Form 4/A that corrects the share count replaces its original»
- accepted: AUTO-20261214-9 ← docs/backlog/proposals/2026-12-14-analyst.md#1 «A BUY refused for a stale last trade says the trade is too old, not "No last price available"»
- accepted: AUTO-20261214-10 ← docs/backlog/proposals/2026-12-14-analyst.md#2 «The 15-minute verdict lifetime lives in one constant»
- accepted: AUTO-20261214-11 ← docs/backlog/proposals/2026-12-14-analyst.md#3 «README's decision list names every D-NNN entry, and a test keeps it so»
- accepted: AUTO-20261214-12 ← docs/backlog/proposals/2026-12-14-analyst.md#4 «An amended Form 4 that corrects the share count replaces the original purchase instead of adding to it»
- accepted: AUTO-20261214-13 ← docs/backlog/proposals/2026-12-14-user.md#1 «A daily loss stop that cannot be checked at the fill does not send the raw exception to Telegram»
- accepted: AUTO-20261214-14 ← docs/backlog/proposals/2026-12-14-user.md#2 «The daily loss stop refusal at the fill says how much was lost, against which limit, and until when»
- accepted: AUTO-20261214-15 ← docs/backlog/proposals/2026-12-14-user.md#3 «Refusals at the fill show stored stops as prices, not with six database decimals»
- accepted: AUTO-20261214-16 ← docs/backlog/proposals/2026-12-14-user.md#4 «In AUTO, a BUY refused or failed at the fill reaches the operator, not only the log»
- accepted: AUTO-20261214-17 ← docs/backlog/proposals/2026-12-14-user.md#5 «After a BUY fill, the operator is told which stop and trailing exit now guard the position»
- accepted: AUTO-20261214-18 ← docs/backlog/proposals/2026-12-14-user.md#6 «A price typed when no trade is waiting gets an answer instead of silence»
- accepted: AUTO-20261214-19 ← issue#380#1 «Keep genuine same-key insider lots apart when applying a Form 4/A»

## 2026-12-15
- accepted: AUTO-20261215-1 ← issue#389#1 «Refuse "." and URL-unsafe characters in EDGAR document names»
- accepted: AUTO-20261215-2 ← issue#391#1 «Make R4's novelty replay incremental per issuer»
- left for Aika: issue#393#1 «R4 loses a cluster when the issuer's latest filing carries a variant ticker»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261215-3 ← docs/backlog/tech-debt/2026-12-15-BT-009-1.md#1 «Measure and index R4's per-day cluster search»
- accepted: AUTO-20261215-4 ← docs/backlog/tech-debt/2026-12-15-BT-009-2.md#1 «Decide whether an R4 cluster skipped by the liquidity filter is offered later»
- accepted: AUTO-20261215-5 ← docs/backlog/tech-debt/2026-12-15-BT-009-3.md#1 «Make EdgarClientTest.realClockKeepsTheGapToo measure the gap where the client measures it»
- left for Aika: issue#394#1 «Move FiledTransaction to application/insider and let InsiderContextLine take it»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261215-6 ← issue#397#1 «Describe R4's filing-date handling (FiledTransaction) in docs/edgar.md»
- accepted: AUTO-20261215-7 ← docs/backlog/tech-debt/2026-12-15-SB-411-1.md#1 «Make EdgarClientTest.realClockKeepsTheGapToo deterministic»
- accepted: AUTO-20261215-8 ← docs/backlog/tech-debt/2026-12-15-SB-411-2.md#1 «Let InsiderContextLine take FiledTransaction now that BT-009 has landed»
- accepted: AUTO-20261215-9 ← docs/backlog/tech-debt/2026-12-15-BT-026-1.md#1 «Backtest crashes when a held position's shares round to zero after a split»
- accepted: AUTO-20261215-10 ← docs/backlog/proposals/2026-12-15-analyst.md#1 «R4 does not offer a cluster again when its purchases are re-filed as Form 4/A»
- accepted: AUTO-20261215-11 ← docs/backlog/proposals/2026-12-15-analyst.md#2 «R4 finds the symbol of a cluster whose latest Form 4 typed the ticker in lower case or with spaces»
- accepted: AUTO-20261215-12 ← docs/backlog/proposals/2026-12-15-analyst.md#3 «A filed insider transaction cannot be dated after its own filing»
- accepted: AUTO-20261215-13 ← docs/backlog/proposals/2026-12-15-analyst.md#4 «A database error at the fill reaches Telegram as the exception class, not as SQL»
- accepted: AUTO-20261215-14 ← docs/backlog/proposals/2026-12-15-analyst.md#5 «An exit whose SELL cannot be created does not send SQL to Telegram»
- accepted: AUTO-20261215-15 ← docs/backlog/proposals/2026-12-15-user.md#1 «A database failure after the verdict reaches Telegram as "database error", not as SQL»
- accepted: AUTO-20261215-16 ← docs/backlog/proposals/2026-12-15-user.md#2 «A verdict refused because a prompt is still waiting says what waits and what to do»
- accepted: AUTO-20261215-17 ← docs/backlog/proposals/2026-12-15-user.md#3 «A SELL refused by the trade count or the holding period says the shares stay guarded»
- accepted: AUTO-20261215-18 ← docs/backlog/proposals/2026-12-15-user.md#4 «A BUY refused because Claude asked for less than one share says what Claude asked»
- accepted: AUTO-20261215-19 ← docs/backlog/proposals/2026-12-15-user.md#5 «The BUY prompt shows ATR(14) with two decimals»
- accepted: AUTO-20261215-20 ← docs/backlog/tech-debt/2026-12-15-SB-601-1.md#1 «Pin the Telegram message limit to one value across application and adapters»

## 2026-12-16
- accepted: AUTO-20261216-1 ← docs/backlog/proposals/2026-12-16-summary.md#1 «Close a backtest position whose shares round to zero after a split as cash in lieu»
- left for Aika: issue#412#1 «Review jobs send a database failure to Telegram as "database error", not as SQL»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261216-2 ← docs/backlog/tech-debt/2026-12-16-SB-605-1.md#1 «Mask database exception messages in the nightly and weekly review messages»
- accepted: AUTO-20261216-3 ← docs/backlog/tech-debt/2026-12-16-AUTO-20261216-2-1.md#1 «Move the operator failure text into one shared helper»
- accepted: AUTO-20261216-4 ← docs/backlog/proposals/2026-12-16-analyst.md#1 «Guard incoming Telegram chats through a new bot constructor and keep the unguarded ones package-private for tests»
- accepted: AUTO-20261216-5 ← docs/backlog/proposals/2026-12-16-analyst.md#2 «A stored BUY decision that no longer parses leaves the journal reason empty instead of breaking /journal»
- accepted: AUTO-20261216-6 ← docs/backlog/proposals/2026-12-16-analyst.md#3 «/journal says it lists paper trades only when the portfolio source is a file or the broker»
- accepted: AUTO-20261216-7 ← docs/backlog/proposals/2026-12-16-analyst.md#4 «The weekly review's histogram uses WeeklyR's week rule instead of its own date filter»
- accepted: AUTO-20261216-8 ← docs/backlog/proposals/2026-12-16-analyst.md#5 «README lists /journal and the weekly review»
- accepted: AUTO-20261216-9 ← docs/backlog/proposals/2026-12-16-user.md#1 «The weekly review says how many closed trades have no 1R and are left out of its numbers»
- accepted: AUTO-20261216-10 ← docs/backlog/proposals/2026-12-16-user.md#2 «The weekly review ends with one line that says what R, E, drawdown and the streak mean»
- accepted: AUTO-20261216-11 ← docs/backlog/proposals/2026-12-16-user.md#3 «/journal ends with how many trades it shows and what its words mean»
- accepted: AUTO-20261216-12 ← docs/backlog/proposals/2026-12-16-user.md#4 «A journal trade closed by several SELLs says its exit price is the last of N sells»

## 2026-12-17
- accepted: AUTO-20261217-1 ← docs/backlog/tech-debt/2026-12-17-SB-801-1.md#1 «Log the Alpaca stream's error frames, a closed connection and a failed auth at ERROR»
- accepted: AUTO-20261217-2 ← docs/backlog/tech-debt/2026-12-17-SB-801-2.md#1 «Reject the BUY with "no ATR" when the Alpaca circuit breaker is open»
- accepted: AUTO-20261217-3 ← docs/backlog/tech-debt/2026-12-17-SB-802-1.md#1 «Do not retry a Finnhub body that is not JSON»
- accepted: AUTO-20261217-4 ← docs/backlog/tech-debt/2026-12-17-SB-802-2.md#1 «Do not retry Finnhub 401/403 responses»
- accepted: AUTO-20261217-5 ← docs/backlog/tech-debt/2026-12-17-SB-802-3.md#1 «Inject a Clock into FinnhubNewsFeed for the "to" date»
- accepted: AUTO-20261217-6 ← docs/backlog/tech-debt/2026-12-17-SB-802-4.md#1 «Inject a Clock into NewsPoller»
- accepted: AUTO-20261217-7 ← docs/backlog/tech-debt/2026-12-17-SB-802-5.md#1 «Do not turn a Finnhub news item without a headline into a NEWS trigger»
- accepted: AUTO-20261217-8 ← docs/backlog/tech-debt/2026-12-17-SB-803-1.md#1 «Show "n/a", not 0, for a cash balance whose amount or KZT value is unknown in /portfolio»
- accepted: AUTO-20261217-9 ← docs/backlog/tech-debt/2026-12-17-SB-803-2.md#1 «Take "today" of /pnl from an injected Clock in the Telegram bot»
- accepted: AUTO-20261217-10 ← docs/backlog/tech-debt/2026-12-17-SB-803-3.md#1 «Log an execution prompt that could not be sent at ERROR with the stack trace»
- accepted: AUTO-20261217-11 ← docs/backlog/tech-debt/2026-12-17-SB-803-4.md#1 «Pin what the bot does with a malformed or unknown button callback»
- accepted: AUTO-20261217-12 ← docs/backlog/tech-debt/2026-12-17-SB-803-5.md#1 «Keep the Telegram bot token out of TelegramProperties.toString»
- accepted: AUTO-20261217-13 ← issue#443#1 «Log an orderly close of the Alpaca stream at INFO, an abnormal one at ERROR»
- accepted: AUTO-20261217-14 ← docs/backlog/tech-debt/2026-12-17-SB-804-2.md#1 «Read the paper portfolio's snapshot time from the injected Clock»
- left for Aika: docs/backlog/tech-debt/2026-12-17-SB-804-1.md#1 «Index executions by (state, resolved_at) for the nightly review's window queries»: path adapters/src/main/resources/db/migration/V8__executions_state_resolved_at_index.sql is protected, visual, or build/test/contract configuration
- accepted: AUTO-20261217-15 ← docs/backlog/tech-debt/2026-12-17-SB-805-1.md#1 «Reject a live BUY of a symbol held in a currency other than USD or on a venue other than US»
- accepted: AUTO-20261217-16 ← docs/backlog/tech-debt/2026-12-17-SB-805-2.md#1 «Refuse a live SELL that has neither a market price nor an entry from Claude»
- accepted: AUTO-20261217-17 ← docs/backlog/tech-debt/2026-12-17-SB-805-3.md#1 «A database failure while assembling the context reaches Telegram as "database error", not as SQL»
- accepted: AUTO-20261217-18 ← docs/backlog/tech-debt/2026-12-17-SB-805-4.md#1 «Pin that no risk limit reads RiskContext.orderNotionalKzt, and price it with the live currency constant»
- accepted: AUTO-20261217-19 ← docs/backlog/tech-debt/2026-12-17-SB-805-5.md#1 «ContextAssembler reads the 24 h news window from an injected Clock»
- accepted: AUTO-20261217-20 ← docs/backlog/tech-debt/2026-12-17-SB-805-6.md#1 «Tell the operator once when an armed stop cannot be checked by the snapshot poller»
- accepted: AUTO-20261217-21 ← docs/backlog/proposals/2026-12-17-analyst.md#1 «Skip a news item without a headline in NewsPoller instead of in the Finnhub mapper»
- accepted: AUTO-20261217-22 ← docs/backlog/proposals/2026-12-17-analyst.md#2 «The test classpath keeps every live switch off even when .env is exported into the shell»
- accepted: AUTO-20261217-23 ← docs/backlog/proposals/2026-12-17-analyst.md#3 «Mutations: BuySizing»
- accepted: AUTO-20261217-24 ← docs/backlog/proposals/2026-12-17-analyst.md#4 «Mutations: TrailingPolicy»
- accepted: AUTO-20261217-25 ← docs/backlog/proposals/2026-12-17-analyst.md#5 «Mutations: StopNeverLowered»
- accepted: AUTO-20261217-26 ← docs/backlog/proposals/2026-12-17-analyst.md#6 «Mutations: ClosedPositions»
- accepted: AUTO-20261217-27 ← docs/backlog/proposals/2026-12-17-analyst.md#7 «Mutations: the weekly review's WeeklyR, Drawdown and RHistogram»
- left for Aika: issue#449#1 «Store the nightly review in the daily_reviews columns its names describe»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261217-28 ← docs/backlog/proposals/2026-12-17-user.md#1 «A fired exit for a symbol the portfolio does not hold tells the operator instead of only logging»
- accepted: AUTO-20261217-29 ← docs/backlog/proposals/2026-12-17-user.md#2 «The Skipped button of a protective-exit SELL says the shares stay unguarded»
- accepted: AUTO-20261217-30 ← docs/backlog/proposals/2026-12-17-user.md#3 «Tell the operator once when a position's trailing take-profit activates»
- accepted: AUTO-20261217-31 ← docs/backlog/proposals/2026-12-17-user.md#4 «The suggested limit of a trailing exit is shown in whole cents, rounded down»
- accepted: AUTO-20261217-32 ← docs/backlog/proposals/2026-12-17-user.md#5 «The exit alert's suggested limit is shown in whole cents, rounded down»
- accepted: AUTO-20261217-33 ← docs/backlog/tech-debt/2026-12-17-SB-807-1.md#1 «Read the verdict's time from the injected Clock in ClaudeDecisionEngine»
- accepted: AUTO-20261217-34 ← docs/backlog/tech-debt/2026-12-17-SB-807-2.md#1 «Format numbers in R in one place for the nightly and the weekly review»
- accepted: AUTO-20261217-35 ← docs/backlog/tech-debt/2026-12-17-SB-806-1.md#1 «A file cash entry without a balance is a source failure, not 0 KZT»
- accepted: AUTO-20261217-36 ← docs/backlog/tech-debt/2026-12-17-SB-806-2.md#1 «Telegram enabled without a bot token or chat id should fail at startup»
- accepted: AUTO-20261217-37 ← docs/backlog/tech-debt/2026-12-17-SB-806-3.md#1 «Alpaca or Finnhub enabled without its key should fail at startup, naming the property»
- accepted: AUTO-20261217-38 ← docs/backlog/tech-debt/2026-12-17-SB-806-4.md#1 «Keep the Alpaca key and the Finnhub token out of the properties' toString»

## 2026-12-18
- left for Aika: issue#461#1 «Carry a proposal's `rewrites` field into the task it becomes»: path scripts/backlog/backlog.py is protected, visual, or build/test/contract configuration; path scripts/backlog/test_backlog_signalbot_rewrites_intake.py is protected, visual, or build/test/contract configuration
- accepted: AUTO-20261218-1 ← docs/backlog/tech-debt/2026-12-18-SB-808-1.md#1 «Prove that a coherent autonomous start reads the journal»
- accepted: AUTO-20261218-2 ← docs/backlog/tech-debt/2026-12-18-SB-808-2.md#1 «Prove that a disabled autonomous switch never touches the journal»
- accepted: AUTO-20261218-3 ← docs/backlog/tech-debt/2026-12-18-SB-808-3.md#1 «Make the Alpaca-enabled autonomous start check explicit»
- accepted: AUTO-20261218-4 ← docs/backlog/tech-debt/2026-12-18-SB-808-4.md#1 «Make the switch-off-skips-the-feed-check autonomous test explicit»
- accepted: AUTO-20261218-5 ← docs/backlog/tech-debt/2026-12-18-SB-808-5.md#1 «Make the five-argument autonomous constructor test explicit»
- accepted: AUTO-20261218-6 ← docs/backlog/tech-debt/2026-12-18-SB-808-6.md#1 «Make the four-argument snapshot poller test able to fail»
- accepted: AUTO-20261218-7 ← docs/backlog/tech-debt/2026-12-18-SB-808-7.md#1 «Fold the outcome-table completeness check into the message test»
- accepted: AUTO-20261218-8 ← docs/backlog/tech-debt/2026-12-18-SB-808-8.md#1 «Mark the outcome-table key check as a fixture guard»
- accepted: AUTO-20261218-9 ← issue#464#1 «Let the backtest's cash-net-of-fee estimate use BuySizing's share floor»
- accepted: AUTO-20261218-10 ← docs/backlog/tech-debt/2026-12-18-SB-810-1.md#1 «Let the backtest take the daily P&L percent from RiskLimitEvaluator.dailyPnlPct»
- accepted: AUTO-20261218-11 ← docs/backlog/tech-debt/2026-12-18-SB-810-2.md#1 «Compute "ATR as a percent of a price" in one place for the screener and the Claude prompt»
- accepted: AUTO-20261218-12 ← issue#470#1 «Refuse a negative earnings-within-trading-days at startup»
- left for Aika: issue#473#1 «Declare the source trees that file-reading tests scan as inputs of the application test task»: path application/build.gradle.kts is protected, visual, or build/test/contract configuration
- left for Aika: issue#477#1 «A fired guard's delete retry can remove a new fill's untrailed guard with the same stop»: description empty or longer than ~1500 tokens
- left for Aika: issue#478#1 «A fired-guard retry can delete a fill's new guard row written between its read and its delete»: not size S; no paths; no verify; no expect; verify has no command in backticks; no paths in backticks
- accepted: AUTO-20261218-13 ← docs/backlog/proposals/2026-12-18-analyst.md#1 «Reject a live SELL of a symbol held in a currency other than USD or on a venue other than US»
- accepted: AUTO-20261218-14 ← docs/backlog/proposals/2026-12-18-analyst.md#2 «Refuse a Telegram chat id that is not a whole number at startup»
- accepted: AUTO-20261218-15 ← docs/backlog/proposals/2026-12-18-analyst.md#3 «One 14-day earnings horizon for the calendar fetch and the trading-day rule»
- accepted: AUTO-20261218-16 ← docs/backlog/proposals/2026-12-18-analyst.md#4 «A test keeps .env.example's variables bound in application.yml»
- accepted: AUTO-20261218-17 ← docs/backlog/proposals/2026-12-18-analyst.md#5 «Warn at an autonomous start when Telegram is off»
- accepted: AUTO-20261218-18 ← docs/backlog/proposals/2026-12-18-analyst.md#6 «The backtest status reason never prints a comparison its rounding hides»
- accepted: AUTO-20261218-19 ← docs/backlog/proposals/2026-12-18-analyst.md#7 «The ATR label in the Claude prompt and the BUY prompt comes from AtrWindow.PERIOD»
- accepted: AUTO-20261218-20 ← issue#480#1 «A fired stop of a guard re-armed stop-only (inconsistent trailing state) is never deleted on retry»
- accepted: AUTO-20261218-21 ← docs/backlog/tech-debt/2026-12-18-AUTO-20261128-1-2.md#1 «Keep the position_guards level scale (6) in one place»
- left for Aika: docs/backlog/tech-debt/2026-12-18-AUTO-20261128-1-1.md#1 «Keep a fired guard's failed delete across a real process restart»: not size S
- accepted: AUTO-20261218-22 ← docs/backlog/proposals/2026-12-18-user.md#1 «The "stop is not being checked" alert says which levels to watch by hand»
- accepted: AUTO-20261218-23 ← docs/backlog/proposals/2026-12-18-user.md#2 «`/start` and `/help` answer with the list of commands»
- accepted: AUTO-20261218-24 ← docs/backlog/proposals/2026-12-18-user.md#3 «After a restart, the bot says it is back, which stops are armed, and that a pending fill-price question is gone»
- accepted: AUTO-20261218-25 ← issue#484#1 «Pick the live-path position by venue and currency, not the first row with the symbol»
- accepted: AUTO-20261218-26 ← issue#486#1 «Refuse a Telegram chat id with leading zeros, -0 or outside the long range at startup»

## 2026-12-19
- accepted: AUTO-20261219-1 ← issue#489#1 «Decide whether the live single-symbol cap counts the symbol's rows on every venue»
- accepted: AUTO-20261219-2 ← docs/backlog/proposals/2026-12-19-summary.md#1 «Let Alpaca daily-bars transport failures reach the retry and stop retrying malformed Alpaca bodies»
- accepted: AUTO-20261219-3 ← issue#493#1 «Treat an unparseable Alpaca body as a SourceFailureException so the alpaca retry does not repeat it»
- left for Aika: issue#496#1 «Point the SB-042 docs at the current LiveDecisionHandler line for "context unavailable"»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261219-4 ← issue#497#1 «Refresh the stale code pointers in the SB-042 FX plan (sizing line, wallet lines, exit path, test counts)»
- accepted: AUTO-20261219-5 ← docs/backlog/tech-debt/2026-11-28-SB-042-1.md#1 «Put an FxRateSource port behind FxConverter with a fixed source, no change in behaviour»
- accepted: AUTO-20261219-6 ← docs/backlog/tech-debt/2026-11-28-SB-042-1.md#2 «Parse the National Bank of Kazakhstan rates XML from fixture files»
- accepted: AUTO-20261219-7 ← docs/backlog/tech-debt/2026-11-28-SB-042-1.md#3 «Reject a BUY when the FX rate is missing or stale»
- accepted: AUTO-20261219-8 ← docs/backlog/tech-debt/2026-11-28-SB-042-1.md#4 «Read USD/KZT and EUR/KZT from the National Bank of Kazakhstan when signalbot.fx.source=nbk»
- accepted: AUTO-20261219-9 ← issue#501#1 «Skip a listed symbol the history store cannot store instead of aborting the load»
- accepted: AUTO-20261219-10 ← issue#505#1 «Apply the loader's "newer than last stored date" filter before judging a symbol refused»
- accepted: AUTO-20261219-11 ← issue#504#1 «Stop re-downloading a whole chunk from 2015 for a listed symbol that has no stored bars»
- accepted: AUTO-20261219-12 ← issue#508#1 «Read a refused bar's date through AlpacaBarsMapper instead of a copy in HistoryLoader»
- accepted: AUTO-20261219-13 ← docs/backlog/proposals/2026-12-19-analyst.md#1 «Skip a symbol whose adjusted and raw series would not cover the same dates after a load»
- accepted: AUTO-20261219-14 ← docs/backlog/proposals/2026-12-19-analyst.md#2 «Treat a bar with a zero open, high, low or close as refused in the history loader»
- accepted: AUTO-20261219-15 ← docs/backlog/proposals/2026-12-19-analyst.md#3 «A repeated bar date in one Alpaca series is a source failure naming the symbol, not an IllegalArgumentException from the store»
- accepted: AUTO-20261219-16 ← docs/backlog/proposals/2026-12-19-user.md#1 «A refused fill reply says the trade is not in the paper wallet and what that means if it was made at the broker»
- accepted: AUTO-20261219-17 ← docs/backlog/proposals/2026-12-19-user.md#2 «Pressing Executed on an execution that no longer waits says what its state means»
- accepted: AUTO-20261219-18 ← docs/backlog/proposals/2026-12-19-user.md#3 «The BUY prompt shows what the trade costs in tenge, with the FX rate and the buy fee»
- accepted: AUTO-20261219-19 ← issue#520#1 «Pin the cutoff of the series-alignment check in HistoryLoader»
- left for Aika: issue#521#1 «Detect stored history whose adjusted and raw series already disagree on dates»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261219-20 ← issue#524#1 «Report a stored bar with a zero price before a backtest uses it»

## 2026-12-20
- accepted: AUTO-20261220-1 ← docs/backlog/proposals/2026-12-20-summary.md#1 «Skip a symbol the history store cannot store before chunking, through a public HistoryStore check»
- accepted: AUTO-20261220-2 ← docs/backlog/proposals/2026-12-20-summary.md#2 «Record AUTO-20261130-10 as already done by #96»
- accepted: AUTO-20261220-3 ← docs/backlog/proposals/2026-12-20-summary.md#3 «Record AUTO-20261130-4 as already done by #134 and #157»
- accepted: AUTO-20261220-4 ← docs/backlog/proposals/2026-12-20-summary.md#4 «Record AUTO-20261130-2 as already done by #119»
- accepted: AUTO-20261220-5 ← docs/backlog/proposals/2026-12-20-summary.md#5 «Record AUTO-20261130-1 as already done by #111»
- left for Aika: issue#539#1 «Align AUTO-20261213-9's expected /pnl text with the labelled "Realized today" line»: path docs/backlog/QUEUE.md is protected, visual, or build/test/contract configuration
- left for Aika: issue#541#1 «/portfolio FX line says "configured" even when the portfolio source may supply a live rate»: description empty or longer than ~1500 tokens
- accepted: AUTO-20261220-6 ← issue#545#1 «Pin the AUTO autoFillDelay edge of the sweep with a fixed Clock»
- accepted: AUTO-20261220-7 ← docs/backlog/proposals/2026-12-20-analyst.md#1 «The fill-time daily loss stop reads its Almaty day from ExecutionService's injected clock»
- accepted: AUTO-20261220-8 ← docs/backlog/proposals/2026-12-20-analyst.md#2 «/portfolio names where its FX rate comes from instead of calling a file or private rate "configured"»
- accepted: AUTO-20261220-9 ← docs/backlog/proposals/2026-12-20-analyst.md#3 «A decimal comma counts only between two digits: ",5" and "5," get "Invalid price"»
- accepted: AUTO-20261220-10 ← docs/backlog/proposals/2026-12-20-analyst.md#4 «ScreenPassRule writes maxPrice at a fixed scale so one price is one variant in the run log»
- accepted: AUTO-20261220-11 ← docs/backlog/proposals/2026-12-20-analyst.md#5 «README no longer says the earnings blackout waits for SB-020»
- accepted: AUTO-20261220-12 ← docs/backlog/tech-debt/2026-12-20-AUTO-20261201-23-1.md#1 «Check the held position before an add-on BUY reuses a stored guard row»
- accepted: AUTO-20261220-13 ← docs/backlog/proposals/2026-12-20-user.md#1 «A holding-period refusal also says the allowed time in Almaty, to the minute»
- accepted: AUTO-20261220-14 ← docs/backlog/proposals/2026-12-20-user.md#2 «Pin that a Finnhub network error (not an HTTP status) never carries the token»
- accepted: AUTO-20261220-15 ← docs/backlog/tech-debt/2026-12-20-AUTO-20261220-12-1.md#1 «Show no kept stop in the BUY prompt when the stored guard row has no held position»
- accepted: AUTO-20261220-16 ← issue#556#1 «Flag order-method declarations whose name only contains the order verb»
- left for Aika: issue#557#1 «The "symbol is held" check exists twice: BUY prompt and fill can drift apart»: description empty or longer than ~1500 tokens

## 2026-12-21
- accepted: AUTO-20261221-1 ← issue#562#1 «Show the round-trip fees in a BUY risk rejection that only fees cause»
- accepted: AUTO-20261221-2 ← docs/backlog/proposals/2026-12-21-summary.md#1 «Name the trade and the currency in the fill-price request, with the ref price in the prompt's display format»
- accepted: AUTO-20261221-3 ← issue#569#1 «Say why a BUY has no entry price when the feed's last is not positive»

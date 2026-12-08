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

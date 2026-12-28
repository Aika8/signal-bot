package io.github.signalbot.application.backtest;

import io.github.signalbot.application.trigger.ExitType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Objects;

/**
 * One closed trade of a {@link Simulation}. Levels are given on both scales (D-010 §4): the adjusted ones the stop,
 * the exit guard and R work in, and the raw ones the shares and fees were computed on. Money is in the account's
 * currency (USD, fx 1).
 *
 * @param symbol        the symbol
 * @param decisionDay   the day D the rule ranked it top, on its close
 * @param entryDay      the day it was bought, at the open (D + 1)
 * @param exitDay       the day it was sold
 * @param exitType      what fired the exit; null only for a {@code cashInLieu} trade (no guard exit)
 * @param sharesAtEntry raw shares bought on {@code entryDay}
 * @param sharesAtExit  raw shares sold on {@code exitDay} ({@code PriceScale.shares}: a split in between changes it)
 * @param entry         adjusted entry price, slippage included
 * @param stop          adjusted stop
 * @param exit          adjusted exit price, slippage included
 * @param rawEntry      entry on the raw scale of {@code entryDay}
 * @param rawStop       stop on the raw scale of {@code entryDay}
 * @param rawExit       exit on the raw scale of {@code exitDay}
 * @param fees          buy fee + sell fee
 * @param netResult     raw proceeds − raw cost − fees ({@code RMultiple.netResultKzt})
 * @param oneR          the risk taken at entry ({@code SizeDecision.riskKzt})
 * @param r             {@code RMultiple.of(netResult, oneR)}
 * @param cashInLieu    true when a split left less than half a share and the position was paid out on
 *                      {@code exitDay} at its raw close × the fractional shares, no sell fee
 *                      ({@code sharesAtExit} 0; Backlog run, AUTO-20261215-9), or when its series ended and
 *                      it was paid out at the last close ({@code sharesAtExit} = the shares held; D-012)
 */
public record BacktestTrade(String symbol, LocalDate decisionDay, LocalDate entryDay, LocalDate exitDay,
                            ExitType exitType, long sharesAtEntry, long sharesAtExit,
                            BigDecimal entry, BigDecimal stop, BigDecimal exit,
                            BigDecimal rawEntry, BigDecimal rawStop, BigDecimal rawExit,
                            BigDecimal fees, BigDecimal netResult, BigDecimal oneR, BigDecimal r,
                            boolean cashInLieu) {

    /** A trade closed by the exit guard ({@code cashInLieu} false). */
    public BacktestTrade(String symbol, LocalDate decisionDay, LocalDate entryDay, LocalDate exitDay,
                         ExitType exitType, long sharesAtEntry, long sharesAtExit,
                         BigDecimal entry, BigDecimal stop, BigDecimal exit,
                         BigDecimal rawEntry, BigDecimal rawStop, BigDecimal rawExit,
                         BigDecimal fees, BigDecimal netResult, BigDecimal oneR, BigDecimal r) {
        this(symbol, decisionDay, entryDay, exitDay, exitType, sharesAtEntry, sharesAtExit, entry, stop, exit,
                rawEntry, rawStop, rawExit, fees, netResult, oneR, r, false);
    }

    public BacktestTrade {
        Objects.requireNonNull(symbol, "symbol");
        Objects.requireNonNull(decisionDay, "decisionDay");
        Objects.requireNonNull(entryDay, "entryDay");
        Objects.requireNonNull(exitDay, "exitDay");
        if (!cashInLieu) {
            Objects.requireNonNull(exitType, "exitType");
        }
        Objects.requireNonNull(entry, "entry");
        Objects.requireNonNull(stop, "stop");
        Objects.requireNonNull(exit, "exit");
        Objects.requireNonNull(rawEntry, "rawEntry");
        Objects.requireNonNull(rawStop, "rawStop");
        Objects.requireNonNull(rawExit, "rawExit");
        Objects.requireNonNull(fees, "fees");
        Objects.requireNonNull(netResult, "netResult");
        Objects.requireNonNull(oneR, "oneR");
        Objects.requireNonNull(r, "r");
    }
}

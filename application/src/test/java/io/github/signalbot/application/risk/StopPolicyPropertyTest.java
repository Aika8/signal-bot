package io.github.signalbot.application.risk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Properties of {@link StopPolicy#forBuy} (D-002, D-007) over random (entry, Claude stop, ATR) inputs from one fixed
 * seed. The band and the replacement stop are computed from the class's starting values ({@code MIN_ATR},
 * {@code MAX_ATR}, {@code K}), never from literals.
 *
 * <p>Entry is drawn from 1.00 … 1000.00, ATR mostly from 0.01 … entry / 4 and sometimes up to entry (so the ATR stop
 * can reach zero or below), both in whole cents. Claude's stop is {@code entry − f × ATR} rounded to cents, with
 * {@code f} drawn from −1 … 5, so it lands above the entry, inside the band, too tight and too wide; one input in ten
 * has no Claude stop and one in twenty has a stop at or below zero.
 */
class StopPolicyPropertyTest {

    private static final long SEED = 20261213L;
    private static final int INPUTS = 1_000;

    @Test
    void randomInputsKeepTheStopProperties() {
        Random random = new Random(SEED);
        int claude = 0;
        int atrStops = 0;
        int empty = 0;
        for (int i = 0; i < INPUTS; i++) {
            BigDecimal entry = cents(100 + random.nextInt(100_000 - 100 + 1));
            BigDecimal atr = randomAtr(random, entry);
            BigDecimal claudeStop = randomClaudeStop(random, entry, atr);
            String where = "seed " + SEED + ", input " + i + ": entry " + entry + ", Claude stop " + claudeStop
                    + ", ATR " + atr;

            BigDecimal bandLow = entry.subtract(StopPolicy.MAX_ATR.multiply(atr));
            BigDecimal bandHigh = entry.subtract(StopPolicy.MIN_ATR.multiply(atr));
            BigDecimal atrStop = entry.subtract(StopPolicy.K.multiply(atr));
            boolean claudeInBand = claudeStop != null && claudeStop.signum() > 0
                    && claudeStop.compareTo(bandLow) >= 0 && claudeStop.compareTo(bandHigh) <= 0;

            Optional<StopDecision> result = StopPolicy.forBuy(entry, claudeStop, Optional.of(atr));

            if (result.isEmpty()) {
                if (claudeInBand || atrStop.signum() > 0) {
                    fail(where + ": no stop, though Claude's stop was in the band or the ATR stop " + atrStop
                            + " is above zero");
                }
                empty++;
                continue;
            }
            StopDecision d = result.get();
            String context = where + " -> " + d;

            assertTrue(d.stop().compareTo(entry) < 0, () -> context + ": stop not below entry");
            assertTrue(d.stop().compareTo(bandLow) >= 0, () -> context + ": stop below entry − MAX_ATR × ATR "
                    + bandLow);
            assertTrue(d.stop().compareTo(bandHigh) <= 0, () -> context + ": stop above entry − MIN_ATR × ATR "
                    + bandHigh);
            assertTrue(d.atr().compareTo(atr) == 0, () -> context + ": ATR not carried");
            assertTrue(sameOrBothNull(claudeStop, d.claudeStop()), () -> context + ": Claude's stop not carried");

            if (claudeInBand) {
                assertTrue(d.source() == StopSource.CLAUDE, () -> context + ": Claude's stop in band, source "
                        + d.source());
                assertTrue(d.stop().compareTo(claudeStop) == 0, () -> context + ": CLAUDE stop is not Claude's stop");
                claude++;
            } else {
                assertTrue(d.source() == StopSource.ATR, () -> context + ": Claude's stop outside band, source "
                        + d.source());
                atrStops++;
            }
            if (d.source() == StopSource.ATR) {
                assertTrue(d.stop().compareTo(atrStop) == 0, () -> context + ": ATR stop is not entry − K × ATR "
                        + atrStop);
            }
        }
        int c = claude;
        int a = atrStops;
        int e = empty;
        String counts = "seed " + SEED + ": CLAUDE " + c + ", ATR " + a + ", empty " + e;
        assertTrue(c > 100 && a > 100 && e > 0, () -> counts + ": the inputs do not cover every outcome");
    }

    private static BigDecimal randomAtr(Random random, BigDecimal entry) {
        long entryCents = entry.movePointRight(2).longValueExact();
        long maxCents = random.nextInt(10) == 0 ? entryCents : Math.max(1, entryCents / 4);
        return cents(1 + random.nextLong(maxCents));
    }

    private static BigDecimal randomClaudeStop(Random random, BigDecimal entry, BigDecimal atr) {
        int kind = random.nextInt(20);
        if (kind < 2) {
            return null;
        }
        if (kind == 2) {
            return cents(-random.nextInt(1_000));
        }
        // f in -1.00 … 5.00 ATR below the entry, in hundredths
        BigDecimal f = BigDecimal.valueOf(random.nextInt(601) - 100, 2);
        return entry.subtract(f.multiply(atr)).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal cents(long cents) {
        return BigDecimal.valueOf(cents, 2);
    }

    private static boolean sameOrBothNull(BigDecimal expected, BigDecimal actual) {
        if (expected == null || actual == null) {
            return expected == actual;
        }
        return expected.compareTo(actual) == 0;
    }
}

package io.github.signalbot.application.risk;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.EnumMap;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Properties of the D-003 size rule in {@link PositionSizer} over random inputs from one fixed seed, with the starting
 * values of {@link RiskLimits#defaults()} (1 % risk per trade).
 *
 * <ul>
 *   <li>the quantity is never above Claude's quantity, the concentration cap or the cash cap;</li>
 *   <li>a bought quantity costs at most the risk budget: {@code quantity × riskPerShareKzt + fees ≤ 1 %};</li>
 *   <li>a wider stop (everything else equal) never gives a larger quantity;</li>
 *   <li>{@code limitedBy} names a bound that binds: the quantity equals that bound, and for {@code RISK} one more share
 *       would break the budget.</li>
 * </ul>
 *
 * The failure message carries the whole input, so a failing case can be replayed by hand.
 */
class PositionSizerPropertyTest {

    private static final long SEED = 20261213L;
    private static final int CASES = 1_000;

    private final RiskLimits limits = RiskLimits.defaults();
    private final PositionSizer sizer = new PositionSizer(limits);

    private record Input(BigDecimal totalValueKzt, BigDecimal entry, BigDecimal stop, BigDecimal fxToKzt,
                         BigDecimal feesKzt, OptionalLong claudeQty, long concentrationCapQty, long cashQty) {

        SizeDecision sizeWith(PositionSizer sizer) {
            return sizer.size(totalValueKzt, entry, stop, fxToKzt, feesKzt, claudeQty, concentrationCapQty, cashQty);
        }

        Input withStop(BigDecimal newStop) {
            return new Input(totalValueKzt, entry, newStop, fxToKzt, feesKzt, claudeQty, concentrationCapQty, cashQty);
        }
    }

    private enum Bound { RISK, CLAUDE, CONCENTRATION, CASH }

    @Test
    void randomInputsKeepTheSizeProperties() {
        Random random = new Random(SEED);
        Map<Bound, Integer> seen = new EnumMap<>(Bound.class);
        int bought = 0;
        for (int c = 0; c < CASES; c++) {
            Input in = randomInput(random);
            String where = "seed " + SEED + ", case " + c + ", input " + in;
            SizeDecision d = in.sizeWith(sizer);
            long qty = d.quantity();

            if (in.claudeQty().isPresent() && qty > in.claudeQty().getAsLong()) {
                fail(where + ": quantity " + qty + " above Claude's");
            }
            if (qty > in.concentrationCapQty()) {
                fail(where + ": quantity " + qty + " above the concentration cap");
            }
            if (qty > in.cashQty()) {
                fail(where + ": quantity " + qty + " above the cash cap");
            }

            BigDecimal budget = in.totalValueKzt().multiply(limits.riskPerTradePct());
            BigDecimal rps = in.entry().subtract(in.stop()).multiply(in.fxToKzt());
            if (qty >= 1 && costOf(qty, rps, in.feesKzt()).compareTo(budget) > 0) {
                fail(where + ": " + qty + " shares × " + rps + " + fees " + in.feesKzt() + " exceed budget " + budget);
            }

            BigDecimal widerStop = widerStop(random, in.stop());
            SizeDecision wider = in.withStop(widerStop).sizeWith(sizer);
            if (wider.quantity() > qty) {
                fail(where + ": stop " + widerStop + " gives " + wider.quantity() + " shares, stop " + in.stop()
                        + " gives " + qty);
            }

            Bound bound = Bound.valueOf(d.limitedBy());
            seen.merge(bound, 1, Integer::sum);
            switch (bound) {
                case RISK -> {
                    if (costOf(qty + 1, rps, in.feesKzt()).compareTo(budget) <= 0) {
                        fail(where + ": limitedBy RISK but " + (qty + 1) + " shares still fit budget " + budget);
                    }
                }
                case CLAUDE -> requireEqual(where, bound, qty, in.claudeQty().orElse(-1));
                case CONCENTRATION -> requireEqual(where, bound, qty, in.concentrationCapQty());
                case CASH -> requireEqual(where, bound, qty, in.cashQty());
            }
            if (qty >= 1) {
                bought++;
            }
        }

        // The generator must reach every branch, or the properties above prove little.
        for (Bound b : Bound.values()) {
            assertTrue(seen.getOrDefault(b, 0) >= 20, () -> "limitedBy " + b + " seen only " + seen.get(b) + " times");
        }
        int boughtCases = bought;
        assertTrue(boughtCases >= CASES / 4, () -> "only " + boughtCases + " cases bought anything");
        assertTrue(boughtCases <= CASES - 50, () -> "only " + (CASES - boughtCases) + " cases were rejected");
    }

    private static void requireEqual(String where, Bound bound, long qty, long boundQty) {
        if (qty != boundQty) {
            fail(where + ": limitedBy " + bound + " (" + boundQty + ") but quantity is " + qty);
        }
    }

    private static BigDecimal costOf(long qty, BigDecimal riskPerShareKzt, BigDecimal feesKzt) {
        return riskPerShareKzt.multiply(BigDecimal.valueOf(qty)).add(feesKzt);
    }

    private static Input randomInput(Random random) {
        BigDecimal totalValue = cents(random, 100_000_00L, 500_000_000_00L);
        BigDecimal entry = cents(random, 1_00L, 2_000_00L);
        long entryCents = entry.movePointRight(2).longValueExact();
        // stop 0.5 % … 30 % below entry, at least one cent
        long distanceCents = Math.max(1, Math.round(entryCents * (0.005 + random.nextDouble() * 0.295)));
        BigDecimal stop = BigDecimal.valueOf(entryCents - distanceCents, 2);
        BigDecimal fx = random.nextInt(4) == 0 ? BigDecimal.ONE : cents(random, 400_00L, 600_00L);
        BigDecimal budget = totalValue.multiply(RiskLimits.defaults().riskPerTradePct());
        // fees from zero to 120 % of the budget, so some cases leave no room at all
        BigDecimal fees = budget.multiply(BigDecimal.valueOf(random.nextInt(1_201), 3)).setScale(2,
                RoundingMode.HALF_UP);
        OptionalLong claude = random.nextInt(4) == 0 ? OptionalLong.empty() : OptionalLong.of(capQty(random));
        return new Input(totalValue, entry, stop, fx, fees, claude, capQty(random), capQty(random));
    }

    /** A cap: often generous (so the risk size binds), sometimes tight, sometimes zero. */
    private static long capQty(Random random) {
        return switch (random.nextInt(5)) {
            case 0 -> random.nextInt(3);
            case 1, 2 -> random.nextInt(200);
            default -> 1_000_000L + random.nextInt(1_000_000);
        };
    }

    private static BigDecimal widerStop(Random random, BigDecimal stop) {
        long stopCents = stop.movePointRight(2).longValueExact();
        long lower = 1 + (long) (random.nextDouble() * Math.max(1, stopCents - 1));
        return BigDecimal.valueOf(Math.min(lower, stopCents - 1), 2);
    }

    private static BigDecimal cents(Random random, long minCents, long maxCents) {
        long span = maxCents - minCents + 1;
        return BigDecimal.valueOf(minCents + Math.floorMod(random.nextLong(), span), 2);
    }
}

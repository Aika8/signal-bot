package io.github.signalbot.config;

import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.fx.FxRateSource;
import io.github.signalbot.fx.FxSnapshot;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Optional;

/**
 * The one FX rule: converts amounts to KZT, the base. The rates are the configured constants, or those of a
 * {@link FxRateSource} when one is wired (D-016).
 *
 * <p>Converting never asks how old the rate is: exits, SELLs and bookings use the last good one. Only a new BUY asks
 * {@link #staleReason()}. With a source that never read a rate, converting a foreign amount throws (D-001).
 */
@Component
public class FxConverter {

    private final FxSnapshot fixed;
    /** {@code null} when the rates are fixed. */
    private final FxRateSource source;

    public FxConverter(FxProperties fx) {
        this(fixed(fx), null);
    }

    /** Fails the start-up rather than quietly using the constants when another source was asked for (D-001). */
    @Autowired
    public FxConverter(FxProperties fx, FxSourceProperties settings, ObjectProvider<FxRateSource> source) {
        this(fixed(fx), source.getIfAvailable());
        if (settings.source() != FxSourceProperties.Source.FIXED && this.source == null) {
            throw new IllegalStateException("signalbot.fx.source=" + settings.source()
                    + ", but no such source is wired");
        }
    }

    /** Converts with these rates only: one booking or one valuation pinned to one reading. */
    public FxConverter(FxSnapshot pinned) {
        this(pinned, null);
    }

    private FxConverter(FxSnapshot fixed, FxRateSource source) {
        this.fixed = fixed;
        this.source = source;
    }

    private static FxSnapshot fixed(FxProperties fx) {
        return new FxSnapshot(fx.usdKzt(), fx.eurKzt(), null, FxSnapshot.FIXED);
    }

    public BigDecimal toKzt(BigDecimal amount, Ccy currency) {
        if (amount == null) {
            return BigDecimal.ZERO;
        }
        return currency == Ccy.KZT ? amount : amount.multiply(snapshot().rateOf(currency));
    }

    public BigDecimal rateOf(Ccy currency) {
        return currency == Ccy.KZT ? BigDecimal.ONE : snapshot().rateOf(currency);
    }

    /** The rates in use now. Several conversions that belong together take this once and convert with it. */
    public FxSnapshot snapshot() {
        return source == null ? fixed : source.current();
    }

    /** {@link #snapshot()} when it has a date and can change under a reader; empty for the configured constants. */
    public Optional<FxSnapshot> datedSnapshot() {
        return Optional.of(snapshot()).filter(s -> s.date() != null);
    }

    /** Why no new BUY may be sized now: the rate is too old. Empty when it is fresh, and always for fixed rates. */
    public Optional<String> staleReason() {
        return source == null ? Optional.empty() : source.staleReason();
    }
}

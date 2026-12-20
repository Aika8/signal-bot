package io.github.signalbot.backtest;

import io.github.signalbot.application.backtest.SimulationConfig;
import io.github.signalbot.application.risk.RiskLimits;
import io.github.signalbot.config.TriggerConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;

import java.math.BigDecimal;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The backtest and the live path must apply the same starting values (D-005): the earnings blackout of D-006 and
 * the risk limits of D-003. Each lives in two places today, so this test fails when only one of them changes.
 */
class BlackoutDaysAgreeTest {

    private static final String KEY = "signalbot.risk.earnings-blackout-trading-days";

    @Test
    void backtestBlackoutEqualsLiveDefault() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties props = yaml.getObject();
        assertNotNull(props, "application.yml not found on the classpath");
        String raw = props.getProperty(KEY);
        assertNotNull(raw, KEY + " is missing from application.yml");

        assertEquals(SimulationConfig.EARNINGS_BLACKOUT_TRADING_DAYS, Integer.parseInt(raw.trim()),
                "application.yml (" + KEY + ") and SimulationConfig.EARNINGS_BLACKOUT_TRADING_DAYS must be equal;"
                        + " they change together, only through a backtest (D-005)");
    }

    @Test
    void backtestRiskLimitsEqualLiveLimits() {
        RiskLimits live = new TriggerConfig().riskLimits();
        RiskLimits backtest = SimulationConfig.builder(BigDecimal.TEN, (qty, notional) -> BigDecimal.ZERO)
                .build().limits();

        assertEquals(RiskLimits.defaults(), live, "TriggerConfig.riskLimits() must be RiskLimits.defaults()");
        assertEquals(live, backtest, "TriggerConfig.riskLimits() and SimulationConfig.builder's limits must be"
                + " equal; they change together, only through a backtest (D-005)");
    }
}

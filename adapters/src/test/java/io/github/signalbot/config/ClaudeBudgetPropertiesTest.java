package io.github.signalbot.config;

import io.github.signalbot.config.ClaudeBudgetProperties.Price;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** D-014: the caps, the reserve and the prices of {@code application.yml}, and what stops the start. */
class ClaudeBudgetPropertiesTest {

    private static final String PREFIX = "signalbot.claude.budget.";

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(Wiring.class);

    @Configuration
    @EnableConfigurationProperties({ClaudeBudgetProperties.class, ClaudeProperties.class})
    static class Wiring {
    }

    @Test
    void theShippedConfigurationHoldsTheApprovedCapsAndThePriceOfItsModel() {
        runner.run(context -> {
            assertNull(context.getStartupFailure());
            ClaudeBudgetProperties budget = context.getBean(ClaudeBudgetProperties.class);
            ClaudeProperties claude = context.getBean(ClaudeProperties.class);
            assertEquals(new BigDecimal("1.00"), budget.signalsPerDayUsd());
            assertEquals(new BigDecimal("1.00"), budget.scanUsd());
            assertEquals(new BigDecimal("0.30"), budget.heldReserveUsd());
            assertEquals(4000, claude.maxTokens());
            Price price = budget.prices().get(claude.model());
            assertNotNull(price, "no price for " + claude.model() + " in " + budget.prices().keySet());
            assertEquals(0, new BigDecimal("4").compareTo(price.input()));
            assertEquals(0, new BigDecimal("20").compareTo(price.output()));
        });
    }

    @ParameterizedTest
    @CsvSource({"signals-per-day-usd, 0", "signals-per-day-usd, -1", "scan-usd, 0", "held-reserve-usd, -0.01",
            "held-reserve-usd, 1.00", "held-reserve-usd, 2", "dry-run-chars-per-token, 0",
            "dry-run-output-tokens, 0", "prices.claude-opus-5-5.input, 0", "prices.claude-opus-5-5.output, -20"})
    void aValueThatMakesNoSenseStopsTheStart(String property, String value) {
        runner.withPropertyValues(PREFIX + property + "=" + value).run(context -> {
            assertNotNull(context.getStartupFailure(), property + "=" + value + " should be refused");
            Throwable root = context.getStartupFailure();
            while (root.getCause() != null) {
                root = root.getCause();
            }
            String last = property.substring(property.lastIndexOf('.') + 1);
            assertTrue(root.getMessage().contains(last), root.getMessage());
        });
    }

    @Test
    void aReserveOfZeroIsAllowed() {
        runner.withPropertyValues(PREFIX + "held-reserve-usd=0")
                .run(context -> assertNull(context.getStartupFailure()));
    }

    @Test
    void costsAreRoundedUp() {
        Price price = new Price(new BigDecimal("4"), new BigDecimal("20"), new BigDecimal("5"),
                new BigDecimal("0.20"));
        assertEquals(new BigDecimal("0.000001"), price.cost(0, 0, 0, 1));
        assertEquals(new BigDecimal("0.000025"), price.worstCase(1, 1));
    }
}

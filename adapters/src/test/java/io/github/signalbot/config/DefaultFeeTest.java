package io.github.signalbot.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The default US fee is the broker's public tariff without a subscription (D-016). */
class DefaultFeeTest {

    @Test
    void oneDollarPerOrderAndFifteenCentsPerShare() throws IOException {
        PropertySource<?> yml = new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml")).get(0);

        assertEquals("${FEE_PER_SHARE_USD:0.15}", yml.getProperty("signalbot.paper.fee-per-share-usd"));
        assertEquals("${FEE_PER_ORDER_USD:1.00}", yml.getProperty("signalbot.paper.fee-per-order-usd"));
    }
}

package io.github.signalbot.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@code .env.example}, which every new {@code .env} is copied from, carries the broker's public tariff (D-016). */
class BrokerFeeInEnvExampleTest {

    @Test
    void oneDollarPerOrderAndFifteenCentsPerShare() throws IOException {
        List<String> lines = Files.readAllLines(Path.of("../.env.example"));

        assertTrue(lines.contains("FEE_PER_SHARE_USD=0.15"));
        assertTrue(lines.contains("FEE_PER_ORDER_USD=1.00"));
    }
}

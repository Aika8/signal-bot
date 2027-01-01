package io.github.signalbot.scan;

import io.github.signalbot.domain.port.SourceFailureException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** D-018: the review follows a finished scan on the scan's thread, and only a finished one. */
class ScanLauncherReviewTest {

    private final MarketScan scan = mock(MarketScan.class);
    private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();

    private String next() throws InterruptedException {
        return messages.poll(10, TimeUnit.SECONDS);
    }

    private static ScanRun run(ScanStatus status) {
        return new ScanRun("k", ScanTrigger.MANUAL, Instant.EPOCH, Instant.EPOCH, status, "no data",
                status == ScanStatus.FAILED ? null : new ScanRun.Result(LocalDate.EPOCH, BigDecimal.ONE,
                        BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, 0, Map.of(), List.of()));
    }

    @Test
    void theReviewComesAfterTheScansOwnMessage() throws Exception {
        when(scan.run(any(), any())).thenReturn(run(ScanStatus.DONE));
        try (ScanLauncher launcher = new ScanLauncher(scan, (run, out) ->
                out.accept(run.key() + " reviewed on " + Thread.currentThread().getName()))) {
            launcher.start(ScanTrigger.MANUAL, messages::add, messages::add);

            assertThat(next()).startsWith("Market scan, close of");
            assertThat(next()).isEqualTo("k reviewed on market-scan");
        }
    }

    @Test
    void aFailedReviewIsAMessageAndAFailedScanHasNoReview() throws Exception {
        when(scan.run(any(), any())).thenReturn(run(ScanStatus.DONE), run(ScanStatus.FAILED));
        try (ScanLauncher launcher = new ScanLauncher(scan, (run, out) -> {
            throw new SourceFailureException("claude", "budget spent");
        })) {
            launcher.start(ScanTrigger.MANUAL, messages::add, messages::add);
            next();
            assertThat(next()).startsWith("Stock review FAILED: ").contains("budget spent")
                    .endsWith("The watchlist did not change.");
            while (!launcher.start(ScanTrigger.MANUAL, messages::add, messages::add)) {
                Thread.onSpinWait();
            }
            assertThat(next()).startsWith("Market scan FAILED");
        }
        assertThat(messages).isEmpty();
    }
}

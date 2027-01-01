package io.github.signalbot.scan;

import io.github.signalbot.telegram.OperatorChat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/** D-017: the scan has a thread of its own, so the one scheduler thread (exit checks) is never held; one at a time. */
class ScanLauncherTest {

    private final MarketScan scan = mock(MarketScan.class);
    private final ScanLauncher launcher = new ScanLauncher(scan);
    private final CountDownLatch release = new CountDownLatch(1);
    private final BlockingQueue<String> messages = new LinkedBlockingQueue<>();

    @AfterEach
    void stop() {
        release.countDown();
        launcher.close();
    }

    private static ScanRun failed(String reason) {
        return new ScanRun("k", ScanTrigger.MANUAL, Instant.EPOCH, Instant.EPOCH, ScanStatus.FAILED, reason, null);
    }

    private String next() throws InterruptedException {
        return messages.poll(10, TimeUnit.SECONDS);
    }

    @Test
    void startReturnsWhileTheScanRunsOnItsOwnThreadAndASecondStartIsRefused() throws Exception {
        AtomicReference<String> thread = new AtomicReference<>();
        when(scan.run(any(), any())).thenAnswer(call -> {
            thread.set(Thread.currentThread().getName());
            release.await(10, TimeUnit.SECONDS);
            return failed("no data");
        });

        assertThat(launcher.start(ScanTrigger.MANUAL, messages::add, messages::add)).isTrue();
        assertThat(launcher.start(ScanTrigger.MANUAL, messages::add, messages::add)).isFalse();
        // the cron meets the same guard and does not wait either
        OperatorChat chat = mock(OperatorChat.class);
        new ScanJob(launcher, chat).runScheduled();
        verifyNoMoreInteractions(chat);

        assertThat(messages).isEmpty();
        release.countDown();
        assertThat(next()).startsWith("Market scan FAILED: no data");
        assertThat(thread.get()).isEqualTo("market-scan");
    }

    @Test
    void theScheduledRunSendsItsResultToTheOperator() throws Exception {
        when(scan.run(any(), any())).thenReturn(failed("no data"));
        OperatorChat chat = mock(OperatorChat.class);
        CountDownLatch sent = new CountDownLatch(1);
        org.mockito.Mockito.doAnswer(call -> {
            sent.countDown();
            return null;
        }).when(chat).send(any());

        new ScanJob(launcher, chat).runScheduled();

        assertThat(sent.await(10, TimeUnit.SECONDS)).isTrue();
        verify(chat).send("Market scan FAILED: no data\nNo shortlist was made.");
    }

    @Test
    void anUnexpectedFailureIsAMessageAndABrokenProgressTargetDoesNotStopTheScan() throws Exception {
        when(scan.run(any(), any())).thenAnswer(call -> {
            call.<java.util.function.Consumer<String>>getArgument(1).accept("step");
            throw new IllegalStateException("SELECT secret");
        });

        launcher.start(ScanTrigger.MANUAL, line -> {
            throw new IllegalStateException("telegram is down");
        }, messages::add);

        assertThat(next()).isEqualTo("Market scan FAILED: internal error (IllegalStateException); see the log");
    }
}

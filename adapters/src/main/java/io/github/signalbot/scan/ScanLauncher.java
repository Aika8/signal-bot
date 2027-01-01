package io.github.signalbot.scan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * Runs the scan on a thread of its own. Spring has one scheduler thread, and the exit guard's REST safety net, the
 * execution sweeper and the pollers share it: a scan of several minutes there would leave stops unchecked. One thread
 * and no queue, so a second start is refused while a scan runs, whoever asks.
 */
public class ScanLauncher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ScanLauncher.class);

    private final MarketScan scan;
    private final BiConsumer<ScanRun, Consumer<String>> afterDone;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(0, 1, 1, TimeUnit.MINUTES,
            new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "market-scan");
                thread.setDaemon(true);
                return thread;
            });

    /** Without a review: the shortlist is the end. */
    public ScanLauncher(MarketScan scan) {
        this(scan, (run, messages) -> { });
    }

    /** @param afterDone runs on the scan's thread after the message of a finished scan; not called after a failed one */
    public ScanLauncher(MarketScan scan, BiConsumer<ScanRun, Consumer<String>> afterDone) {
        this.scan = scan;
        this.afterDone = afterDone;
    }

    /**
     * Starts a scan and returns at once.
     *
     * @param progress gets short lines while the scan runs; its failure never stops the scan
     * @param result   gets the final message, whatever happened, and those of the review after it
     * @return false when a scan is already running; nothing was started then
     */
    public boolean start(ScanTrigger trigger, Consumer<String> progress, Consumer<String> result) {
        try {
            executor.execute(() -> runAll(trigger, line -> deliver(progress, line), text -> deliver(result, text)));
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private void runAll(ScanTrigger trigger, Consumer<String> progress, Consumer<String> result) {
        ScanRun run;
        try {
            run = scan.run(trigger, progress);
            result.accept(ScanMessage.format(run));
        } catch (RuntimeException e) {
            LOG.error("Market scan could not be run or recorded", e);
            result.accept("Market scan FAILED: " + (e instanceof MarketScan.AlreadyRunningException ? e.getMessage()
                    : MarketScan.reason(e)));
            return;
        }
        if (run.status() != ScanStatus.DONE) {
            return;
        }
        try {
            afterDone.accept(run, result);
        } catch (RuntimeException e) {
            LOG.error("The review of market scan {} failed", run.key(), e);
            result.accept("Stock review FAILED: " + MarketScan.reason(e) + "\nThe watchlist did not change.");
        }
    }

    private static void deliver(Consumer<String> target, String text) {
        try {
            target.accept(text);
        } catch (RuntimeException e) {
            LOG.warn("Market scan message not delivered: {}", e.getMessage());
        }
    }

    /** Stops a running scan with the service; its row is closed by the next scan's start. */
    @Override
    public void close() {
        executor.shutdownNow();
    }
}

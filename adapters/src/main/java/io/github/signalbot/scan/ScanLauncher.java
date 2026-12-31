package io.github.signalbot.scan;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Runs the scan on a thread of its own. Spring has one scheduler thread, and the exit guard's REST safety net, the
 * execution sweeper and the pollers share it: a scan of several minutes there would leave stops unchecked. One thread
 * and no queue, so a second start is refused while a scan runs, whoever asks.
 */
public class ScanLauncher implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(ScanLauncher.class);

    private final MarketScan scan;
    private final ThreadPoolExecutor executor = new ThreadPoolExecutor(0, 1, 1, TimeUnit.MINUTES,
            new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "market-scan");
                thread.setDaemon(true);
                return thread;
            });

    public ScanLauncher(MarketScan scan) {
        this.scan = scan;
    }

    /**
     * Starts a scan and returns at once.
     *
     * @param progress gets short lines while the scan runs; its failure never stops the scan
     * @param result   gets the final message, whatever happened
     * @return false when a scan is already running; nothing was started then
     */
    public boolean start(ScanTrigger trigger, Consumer<String> progress, Consumer<String> result) {
        try {
            executor.execute(() -> deliver(result, runAndDescribe(trigger, line -> deliver(progress, line))));
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private String runAndDescribe(ScanTrigger trigger, Consumer<String> progress) {
        try {
            return ScanMessage.format(scan.run(trigger, progress));
        } catch (RuntimeException e) {
            LOG.error("Market scan could not be run or recorded", e);
            return "Market scan FAILED: " + (e instanceof MarketScan.AlreadyRunningException ? e.getMessage()
                    : MarketScan.reason(e));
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

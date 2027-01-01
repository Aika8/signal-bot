package io.github.signalbot.telegram;

import io.github.signalbot.scan.ScanLauncher;
import io.github.signalbot.scan.ScanTrigger;

import java.util.function.Consumer;

/** The Telegram {@code /scan} command: starts the market scan on its own thread and answers at once (D-017). */
public class ScanCommand {

    static final String COMMAND = "/scan";
    static final String OFF = "The market scan is off (SCAN_ENABLED=false).";
    static final String STARTED = "Market scan started. It takes up to about 10 minutes; the result comes here.";
    static final String BUSY = "A market scan is already running; wait for its result.";

    private final ScanLauncher launcher;

    /** @param launcher {@code null} when the scan is off */
    public ScanCommand(ScanLauncher launcher) {
        this.launcher = launcher;
    }

    /**
     * Starts a scan unless it is off or one is running.
     *
     * @param later gets the progress lines and the result, on the scan's thread
     * @return the immediate reply
     */
    public String start(Consumer<String> later) {
        if (launcher == null) {
            return OFF;
        }
        return launcher.start(ScanTrigger.MANUAL, later, later) ? STARTED : BUSY;
    }
}

package io.github.signalbot.scan;

import io.github.signalbot.telegram.OperatorChat;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * The weekly scan: Saturday 10:00 Almaty, after Friday's US close. It only hands the scan to {@link ScanLauncher}, so
 * the scheduler thread is free at once; the result goes to the operator's chat.
 */
public class ScanJob {

    private static final Logger LOG = LoggerFactory.getLogger(ScanJob.class);
    static final String DEFAULT_CRON = "0 0 10 * * SAT";

    private final ScanLauncher launcher;
    private final OperatorChat chat;

    public ScanJob(ScanLauncher launcher, OperatorChat chat) {
        this.launcher = launcher;
        this.chat = chat;
    }

    @Scheduled(cron = "${signalbot.scan.cron:" + DEFAULT_CRON + "}", zone = "Asia/Almaty")
    public void runScheduled() {
        if (!launcher.start(ScanTrigger.CRON, line -> LOG.info("Market scan: {}", line), chat::send)) {
            LOG.warn("The weekly market scan is skipped: another scan is running.");
        }
    }
}

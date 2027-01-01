package io.github.signalbot.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Two groups of threads for {@code @Scheduled} jobs (D-013). The jobs that protect held shares — the stop check by
 * request, the retry of a fired exit, the sweep with its fills and reminders — have their own, one each, so a slow
 * Claude, news or Telegram call in another job never delays them. All other jobs share one thread, as before.
 */
@Configuration
public class SchedulingConfig {

    public static final String EXITS = "exitScheduler";
    /** The name Spring looks for when a job names no scheduler. */
    static final String DEFAULT = "taskScheduler";

    @Bean(DEFAULT)
    ThreadPoolTaskScheduler taskScheduler() {
        return scheduler(1, "scheduling-");
    }

    @Bean(EXITS)
    ThreadPoolTaskScheduler exitScheduler() {
        return scheduler(3, "exits-");
    }

    private static ThreadPoolTaskScheduler scheduler(int threads, String prefix) {
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(threads);
        scheduler.setThreadNamePrefix(prefix);
        return scheduler;
    }
}

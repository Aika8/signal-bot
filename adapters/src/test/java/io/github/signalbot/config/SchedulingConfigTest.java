package io.github.signalbot.config;

import io.github.signalbot.execution.ExecutionService;
import io.github.signalbot.execution.ExecutionSweeper;
import io.github.signalbot.trigger.ExitGuardHandler;
import io.github.signalbot.trigger.SnapshotGuardPoller;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;

/** D-013: a job that hangs (Claude, news) does not stop the jobs that protect held shares. */
class SchedulingConfigTest {

    static class StuckJob {
        final CountDownLatch started = new CountDownLatch(1);

        @Scheduled(fixedDelay = 10)
        public void run() throws InterruptedException {
            started.countDown();
            Thread.sleep(60_000);
        }
    }

    @Configuration
    @EnableScheduling
    @Import({SchedulingConfig.class, ExecutionSweeper.class})
    static class Beans {
        @Bean
        ExecutionService executions() {
            return mock(ExecutionService.class);
        }

        @Bean
        StuckJob stuck() {
            return new StuckJob();
        }
    }

    @Test
    void theSweepGoesOnWhileAnotherJobHangs() {
        new ApplicationContextRunner().withUserConfiguration(Beans.class)
                .withPropertyValues("signalbot.execution.sweep-ms=20")
                .run(context -> {
                    assertTrue(context.getBean(StuckJob.class).started.await(5, TimeUnit.SECONDS));
                    verify(context.getBean(ExecutionService.class), timeout(5_000).atLeast(10)).sweep();
                });
    }

    @Test
    void everyExitJobNamesTheExitScheduler() throws NoSuchMethodException {
        for (Method job : new Method[] {ExecutionSweeper.class.getMethod("sweep"),
                SnapshotGuardPoller.class.getMethod("poll"), ExitGuardHandler.class.getMethod("onTick")}) {
            assertEquals(SchedulingConfig.EXITS, job.getAnnotation(Scheduled.class).scheduler(), job.toString());
        }
    }
}

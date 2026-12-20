package io.github.signalbot.config;

import io.github.signalbot.domain.port.CashReader;
import io.github.signalbot.domain.port.PortfolioReader;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Pins the startup guard of CLAUDE.md: {@code portfolio.source=private} without the private broker module (no
 * {@link PortfolioReader}/{@link CashReader} bean) fails fast; other sources, or the module present, start.
 */
class PortfolioSourceConfigTest {

    private static final String GUARD_MESSAGE = "private broker module is not on the classpath";

    private final ApplicationContextRunner runner =
            new ApplicationContextRunner().withUserConfiguration(PortfolioSourceConfig.class);

    @Test
    void privateSourceWithoutTheModuleFailsAtStartup() {
        runner.withPropertyValues("signalbot.portfolio.source=private")
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(causeChainMessages(context.getStartupFailure())).contains(GUARD_MESSAGE);
                });
    }

    @Test
    void paperSourceStartsWithoutAnyReader() {
        runner.withPropertyValues("signalbot.portfolio.source=paper")
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).doesNotHaveBean(PortfolioReader.class);
                    assertThat(context).doesNotHaveBean(CashReader.class);
                });
    }

    @Test
    void privateSourceWithTheModuleBeansStarts() {
        PortfolioReader portfolioReader = mock(PortfolioReader.class);
        CashReader cashReader = List::of;
        runner.withPropertyValues("signalbot.portfolio.source=private")
                .withBean(PortfolioReader.class, () -> portfolioReader)
                .withBean(CashReader.class, () -> cashReader)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context.getBean(PortfolioReader.class)).isSameAs(portfolioReader);
                    assertThat(context.getBean(CashReader.class)).isSameAs(cashReader);
                });
    }

    private static String causeChainMessages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable t = failure; t != null; t = t.getCause()) {
            messages.append(t.getMessage()).append('\n');
        }
        return messages.toString();
    }
}

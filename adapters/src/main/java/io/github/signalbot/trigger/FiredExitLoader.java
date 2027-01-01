package io.github.signalbot.trigger;

import io.github.signalbot.persistence.FiredExitStore;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Hands the fired exits a restart interrupted back to {@link ExitGuardHandler} (D-013). Before {@link GuardLoader}, so
 * that a guard that fired already is not armed again.
 */
@Component
@Order(-1)
public class FiredExitLoader implements ApplicationRunner {

    private final FiredExitStore store;
    private final ExitGuardHandler handler;

    public FiredExitLoader(FiredExitStore store, ExitGuardHandler handler) {
        this.store = store;
        this.handler = handler;
    }

    @Override
    public void run(ApplicationArguments args) {
        handler.restore(store.restore());
    }
}

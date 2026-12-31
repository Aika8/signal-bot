package io.github.signalbot.trigger;

import io.github.signalbot.application.trigger.Debouncer;
import io.github.signalbot.application.trigger.TriggerSignal;
import io.github.signalbot.config.TriggerProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Applies the per-symbol debounce, then acts on a trigger. In dry-run it only logs and counts the Claude call that
 * would have been made ({@link DryRunRecorder}); otherwise the live handler asks Claude.
 */
@Component
public class SignalDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(SignalDispatcher.class);

    private final Debouncer debouncer;
    private final TriggerProperties props;
    private final LiveDecisionHandler liveHandler;
    private final DryRunRecorder dryRunRecorder;

    /** Without a recorder: a dry run only logs. */
    public SignalDispatcher(Debouncer dispatchDebouncer, TriggerProperties props, LiveDecisionHandler liveHandler) {
        this(dispatchDebouncer, props, liveHandler, null);
    }

    @Autowired
    public SignalDispatcher(Debouncer dispatchDebouncer, TriggerProperties props, LiveDecisionHandler liveHandler,
                            DryRunRecorder dryRunRecorder) {
        this.debouncer = dispatchDebouncer;
        this.props = props;
        this.liveHandler = liveHandler;
        this.dryRunRecorder = dryRunRecorder;
    }

    public void dispatch(TriggerSignal signal) {
        if (!debouncer.tryDispatch(signal.symbol(), signal.at())) {
            LOG.debug("Debounced {} {}", signal.symbol(), signal.type());
            return;
        }
        if (props.dryRun()) {
            LOG.info("DRY-RUN trigger [{}] {} - {}", signal.type(), signal.symbol(), signal.reason());
            if (dryRunRecorder != null) {
                dryRunRecorder.record(signal);
            }
            return;
        }
        liveHandler.handle(signal);
    }
}

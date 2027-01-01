package io.github.signalbot.telegram;

import io.github.signalbot.application.scan.Sector;
import io.github.signalbot.persistence.PickStore.Proposal;
import io.github.signalbot.scan.PickReview;
import io.github.signalbot.scan.WatchlistDecisions;
import org.springframework.stereotype.Component;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.InlineKeyboardMarkup;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;

import java.util.ArrayList;
import java.util.List;

/**
 * The review's proposals in Telegram and the operator's answers (D-018): the first list in one message with "Approve"
 * and a decline button per stock, each weekly change in a message of its own; {@code /watchlist} shows what is watched
 * and asks again about what still waits.
 */
@Component
public class WatchlistChat implements PickReview.Prompter {

    static final String COMMAND = "/watchlist";
    static final String CALLBACK = "pick:";
    private static final String APPROVE_LIST = "pick:LIST:";
    private static final String APPROVE_CHANGE = "pick:OK:";
    private static final String DECLINE = "pick:NO:";
    private static final int BUTTONS_PER_ROW = 3;

    private final OperatorChat chat;
    private final WatchlistDecisions decisions;

    public WatchlistChat(OperatorChat chat, WatchlistDecisions decisions) {
        this.chat = chat;
        this.decisions = decisions;
    }

    @Override
    public void ask(List<Proposal> proposals, boolean firstList) {
        if (firstList) {
            chat.send(listText(proposals), listButtons(proposals));
        } else {
            proposals.forEach(p -> chat.send(changeText(p), markup(List.of(List.of(
                    button("Approve", APPROVE_CHANGE + p.id()), button("Decline", DECLINE + p.id()))))));
        }
    }

    /** Answers {@code /watchlist}; what still waits for an answer is asked again. */
    String status() {
        List<Proposal> pending = decisions.pending();
        if (!pending.isEmpty()) {
            ask(pending, decisions.firstList());
        }
        return decisions.status();
    }

    /** Handles a press of one of the buttons above. */
    String answer(String data) {
        long id = Long.parseLong(data.substring(data.lastIndexOf(':') + 1));
        if (data.startsWith(APPROVE_LIST)) {
            return decisions.approveList(id);
        }
        if (data.startsWith(APPROVE_CHANGE)) {
            return decisions.approveChange(id);
        }
        if (data.startsWith(DECLINE)) {
            return decisions.decline(id);
        }
        throw new IllegalArgumentException("unknown button " + data);
    }

    static String listText(List<Proposal> proposals) {
        StringBuilder sb = new StringBuilder("Proposed watchlist: ").append(proposals.size())
                .append(" stocks (paper trading, not advice)\n");
        for (Proposal p : proposals) {
            sb.append('\n').append(describe(p)).append('\n');
        }
        return sb.append("\nDecline the ones you do not want, then approve the rest. Nothing is watched before that.")
                .toString();
    }

    static String changeText(Proposal p) {
        return "Proposed change: " + (p.replaces() == null ? "add " + p.symbol()
                : p.replaces() + " out, " + p.symbol() + " in") + "\n\n" + describe(p);
    }

    private static String describe(Proposal p) {
        return p.symbol() + " — " + p.company() + ", " + Sector.valueOf(p.sector()).label()
                + "\nWhy: " + p.reason() + "\nRisk: " + p.risk();
    }

    private static InlineKeyboardMarkup listButtons(List<Proposal> proposals) {
        List<List<InlineKeyboardButton>> rows = new ArrayList<>();
        for (int i = 0; i < proposals.size(); i += BUTTONS_PER_ROW) {
            rows.add(proposals.subList(i, Math.min(proposals.size(), i + BUTTONS_PER_ROW)).stream()
                    .map(p -> button("Decline " + p.symbol(), DECLINE + p.id())).toList());
        }
        rows.add(List.of(button("Approve the rest", APPROVE_LIST + proposals.get(0).runId())));
        return markup(rows);
    }

    private static InlineKeyboardMarkup markup(List<List<InlineKeyboardButton>> rows) {
        return InlineKeyboardMarkup.builder().keyboard(rows).build();
    }

    private static InlineKeyboardButton button(String text, String data) {
        return InlineKeyboardButton.builder().text(text).callbackData(data).build();
    }
}

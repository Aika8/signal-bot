package io.github.signalbot.config;

import java.util.List;

/** The symbols the bot watches now. The answer may change while the bot runs: ask each time, do not keep it. */
public interface Watchlist {

    List<String> symbols();
}

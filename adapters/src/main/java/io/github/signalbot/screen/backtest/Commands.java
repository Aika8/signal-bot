package io.github.signalbot.screen.backtest;

import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The commands of the {@code screen} CLI ({@code ./gradlew screen --args='…'}, D-010 §6).
 *
 * <ul>
 *   <li>no command: today's screener (PASS/FAIL table);</li>
 *   <li>{@value #HISTORY_LOAD}: {@link HistoryLoader#load()}, then its summary;</li>
 *   <li>anything else: the usage on the error stream and a non-zero exit code.</li>
 * </ul>
 *
 * <p>An argument starting with {@code --} is Spring's own option syntax (a property such as
 * {@code --screen.max-price=100}, which Spring binds itself) and is not a command.
 */
public final class Commands {

    /** Loads both price series of the tradable list into the history store. */
    public static final String HISTORY_LOAD = "history-load";

    /** Exit code of a successful command. */
    public static final int OK = 0;

    /** Exit code of an unknown command or unexpected arguments. */
    public static final int USAGE_ERROR = 2;

    /** Printed for an unknown command. */
    public static final String USAGE = String.join(System.lineSeparator(),
            "usage: ./gradlew screen [--args='<command>']",
            "  (no command)   run the screener and print the PASS/FAIL table",
            "  " + HISTORY_LOAD + "   load both price series of the tradable list into the history store");

    /** The marker file of the repository root. */
    static final String ROOT_MARKER = "settings.gradle.kts";

    /** What each command does; the CLI wires the real screener and loader, tests wire fakes. */
    public interface Actions {

        /** Runs the screener and prints its table. */
        void screen() throws Exception;

        /** Runs the history loader. */
        HistoryLoader.Summary historyLoad();
    }

    private Commands() {
    }

    /**
     * Runs the command named by {@code args}.
     *
     * @return the process exit code: {@link #OK}, or {@link #USAGE_ERROR} for an unknown command
     */
    public static int dispatch(String[] args, Actions actions, PrintStream out, PrintStream err) throws Exception {
        Objects.requireNonNull(actions, "actions");
        Objects.requireNonNull(out, "out");
        Objects.requireNonNull(err, "err");
        List<String> words = args == null ? List.of()
                : Arrays.stream(args).filter(a -> a != null && !a.startsWith("--")).toList();
        if (words.isEmpty()) {
            actions.screen();
            return OK;
        }
        if (words.size() == 1 && words.get(0).equals(HISTORY_LOAD)) {
            out.print(summary(actions.historyLoad()));
            return OK;
        }
        err.println("unknown command: " + String.join(" ", words));
        err.println(USAGE);
        return USAGE_ERROR;
    }

    /** The printed summary of a load: counts, then one line per skipped symbol with its reason. */
    static String summary(HistoryLoader.Summary summary) {
        String nl = System.lineSeparator();
        StringBuilder text = new StringBuilder()
                .append("history-load: listed ").append(summary.listed())
                .append(", written ").append(summary.written().size())
                .append(", skipped ").append(summary.skipped().size()).append(nl);
        for (Map.Entry<String, String> skipped : summary.skipped().entrySet()) {
            text.append("SKIPPED ").append(skipped.getKey()).append(' ').append(skipped.getValue()).append(nl);
        }
        return text.toString();
    }

    /**
     * The repository root: the nearest folder holding {@value #ROOT_MARKER}, walking up from the working directory
     * (Gradle runs the {@code screen} task in {@code adapters/}).
     *
     * @throws IllegalStateException if no folder up to the file-system root holds it
     */
    public static Path repoRoot() {
        return repoRoot(Path.of("").toAbsolutePath());
    }

    static Path repoRoot(Path start) {
        Path from = Objects.requireNonNull(start, "start").toAbsolutePath().normalize();
        for (Path p = from; p != null; p = p.getParent()) {
            if (Files.isRegularFile(p.resolve(ROOT_MARKER))) {
                return p;
            }
        }
        throw new IllegalStateException("no " + ROOT_MARKER + " in " + from + " or any parent folder");
    }
}

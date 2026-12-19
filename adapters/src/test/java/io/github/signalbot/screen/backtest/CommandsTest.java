package io.github.signalbot.screen.backtest;

import io.github.signalbot.config.FxProperties;
import io.github.signalbot.config.PaperWalletProperties;
import io.github.signalbot.screen.ScreenApplication;
import io.github.signalbot.screen.ScreenRunner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** BT-023: the {@code screen} CLI dispatches its arguments to a command. */
class CommandsTest {

    private final ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
    private final ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
    private final PrintStream out = new PrintStream(outBytes, true, StandardCharsets.UTF_8);
    private final PrintStream err = new PrintStream(errBytes, true, StandardCharsets.UTF_8);

    /** Records which command ran. */
    private static final class FakeActions implements Commands.Actions {
        final List<String> calls = new ArrayList<>();
        HistoryLoader.Summary summary = new HistoryLoader.Summary(0, new TreeSet<>(), new TreeMap<>());

        @Override
        public void screen() {
            calls.add("screen");
        }

        @Override
        public HistoryLoader.Summary historyLoad() {
            calls.add("history-load");
            return summary;
        }
    }

    private String out() {
        return outBytes.toString(StandardCharsets.UTF_8);
    }

    private String err() {
        return errBytes.toString(StandardCharsets.UTF_8);
    }

    @Test
    void noArgumentRunsTheScreener() throws Exception {
        FakeActions actions = new FakeActions();

        int code = Commands.dispatch(new String[0], actions, out, err);

        assertThat(code).isZero();
        assertThat(actions.calls).containsExactly("screen");
        assertThat(err()).isEmpty();
    }

    @Test
    void nullArgumentsRunTheScreener() throws Exception {
        FakeActions actions = new FakeActions();

        assertThat(Commands.dispatch(null, actions, out, err)).isZero();
        assertThat(actions.calls).containsExactly("screen");
    }

    @Test
    void springOptionsAreNotCommands() throws Exception {
        FakeActions actions = new FakeActions();

        int code = Commands.dispatch(new String[]{"--screen.max-price=100"}, actions, out, err);

        assertThat(code).isZero();
        assertThat(actions.calls).containsExactly("screen");
    }

    @Test
    void historyLoadRunsTheLoaderAndPrintsItsSummary() throws Exception {
        FakeActions actions = new FakeActions();
        TreeMap<String, String> skipped = new TreeMap<>(Map.of("ZZZ", "split: bad bar", "BAD", "raw: low > high"));
        actions.summary = new HistoryLoader.Summary(5, new TreeSet<>(Set.of("AAPL", "MSFT")), skipped);

        int code = Commands.dispatch(new String[]{"history-load"}, actions, out, err);

        assertThat(code).isZero();
        assertThat(actions.calls).containsExactly("history-load");
        String nl = System.lineSeparator();
        assertThat(out()).isEqualTo("history-load: listed 5, written 2, skipped 2" + nl
                + "SKIPPED BAD raw: low > high" + nl
                + "SKIPPED ZZZ split: bad bar" + nl);
        assertThat(err()).isEmpty();
    }

    @Test
    void historyLoadWithNothingNewPrintsZeroCounts() throws Exception {
        FakeActions actions = new FakeActions();
        actions.summary = new HistoryLoader.Summary(3, new TreeSet<>(), new TreeMap<>());

        assertThat(Commands.dispatch(new String[]{"history-load"}, actions, out, err)).isZero();
        assertThat(out()).isEqualTo("history-load: listed 3, written 0, skipped 0" + System.lineSeparator());
    }

    @Test
    void aFailingLoadPropagates() {
        Commands.Actions failing = new Commands.Actions() {
            @Override
            public void screen() {
            }

            @Override
            public HistoryLoader.Summary historyLoad() {
                throw new IllegalStateException("source down");
            }
        };

        assertThatThrownBy(() -> Commands.dispatch(new String[]{"history-load"}, failing, out, err))
                .isInstanceOf(IllegalStateException.class).hasMessage("source down");
        assertThat(out()).isEmpty();
    }

    @Test
    void anUnknownCommandPrintsTheUsageAndExitsNonZero() throws Exception {
        FakeActions actions = new FakeActions();

        int code = Commands.dispatch(new String[]{"backtst"}, actions, out, err);

        assertThat(code).isEqualTo(Commands.USAGE_ERROR).isNotZero();
        assertThat(actions.calls).isEmpty();
        assertThat(err()).contains("backtst").contains(Commands.USAGE);
        assertThat(out()).isEmpty();
    }

    @Test
    void historyLoadWithExtraWordsIsAUsageError() throws Exception {
        FakeActions actions = new FakeActions();

        int code = Commands.dispatch(new String[]{"history-load", "AAPL"}, actions, out, err);

        assertThat(code).isNotZero();
        assertThat(actions.calls).isEmpty();
        assertThat(err()).contains(Commands.USAGE);
    }

    @Test
    void repoRootWalksUpToTheFolderHoldingSettingsGradleKts(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("settings.gradle.kts"), "rootProject.name = \"x\"");
        Path adapters = Files.createDirectories(dir.resolve("adapters").resolve("build"));

        assertThat(Commands.repoRoot(adapters)).isEqualTo(dir.toAbsolutePath().normalize());
        assertThat(Commands.repoRoot(dir)).isEqualTo(dir.toAbsolutePath().normalize());
    }

    @Test
    void repoRootIgnoresAFolderNamedLikeTheMarker(@TempDir Path dir) throws Exception {
        Files.writeString(dir.resolve("settings.gradle.kts"), "");
        Path inner = Files.createDirectories(dir.resolve("sub"));
        Files.createDirectories(inner.resolve("settings.gradle.kts"));

        assertThat(Commands.repoRoot(inner)).isEqualTo(dir.toAbsolutePath().normalize());
    }

    @Test
    void repoRootThrowsWithoutTheMarker(@TempDir Path dir) {
        // A temp folder normally has no settings.gradle.kts above it; skip the check if one does.
        Path start = dir.resolve("a");
        boolean markerAbove = false;
        for (Path p = dir.toAbsolutePath(); p != null; p = p.getParent()) {
            markerAbove |= Files.isRegularFile(p.resolve("settings.gradle.kts"));
        }
        if (!markerAbove) {
            assertThatThrownBy(() -> Commands.repoRoot(start))
                    .isInstanceOf(IllegalStateException.class).hasMessageContaining("settings.gradle.kts");
        }
    }

    @Test
    void repoRootFromTheTestWorkingDirectoryIsThisRepository() {
        Path root = Commands.repoRoot();

        assertThat(root.resolve("settings.gradle.kts")).isRegularFile();
        assertThat(root.resolve("adapters")).isDirectory();
    }

    @Test
    void theScreenContextWiresTheLoaderAndTheBacktestPropertiesAndExitsNonZeroOnAnUnknownCommand() {
        // An unknown command touches no network: the context starts, the runner prints the usage, nothing is called.
        ConfigurableApplicationContext context = new SpringApplicationBuilder(ScreenApplication.class)
                .web(WebApplicationType.NONE)
                .run("no-such-command");
        try {
            assertThat(context.getBean(ScreenRunner.class).getExitCode()).isEqualTo(Commands.USAGE_ERROR);
            assertThat(context.getBean(HistoryLoader.class)).isNotNull();
            assertThat(context.getBean(FxProperties.class).usdKzt()).isPositive();
            assertThat(context.getBean(PaperWalletProperties.class)).isNotNull();
        } finally {
            assertThat(SpringApplication.exit(context)).isEqualTo(Commands.USAGE_ERROR);
        }
    }
}

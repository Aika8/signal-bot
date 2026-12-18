package io.github.signalbot.application.risk;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** SYMBOL_CONCENTRATION is not produced since D-003: it is deprecated and no main code uses it (SB-958). */
class RejectionReasonUseTest {

    private static final String CONSTANT = "SYMBOL_CONCENTRATION";

    @Test
    void symbolConcentrationIsDeprecated() throws NoSuchFieldException {
        assertNotNull(RejectionReason.class.getField(CONSTANT).getAnnotation(Deprecated.class),
                CONSTANT + " must carry @Deprecated");
    }

    @Test
    void noMainCodeOutsideTheEnumUsesSymbolConcentration() {
        // Gradle runs module tests with the module directory as the working directory.
        List<Path> roots = List.of(Path.of("src/main/java"), Path.of("../adapters/src/main/java"));
        for (Path root : roots) {
            assertTrue(Files.isDirectory(root), "source root missing: " + root.toAbsolutePath());
        }
        List<Path> users = roots.stream()
                .flatMap(RejectionReasonUseTest::javaFiles)
                .filter(file -> !file.getFileName().toString().equals("RejectionReason.java"))
                .filter(RejectionReasonUseTest::mentionsConstant)
                .toList();
        assertEquals(List.of(), users, CONSTANT + " is used outside RejectionReason.java");
    }

    @Test
    void theScanFindsTheConstantInTheEnumItself() {
        Path enumFile = Path.of("src/main/java/io/github/signalbot/application/risk/RejectionReason.java");
        assertTrue(mentionsConstant(enumFile), "the scan must recognise the constant where it is declared");
    }

    private static Stream<Path> javaFiles(Path root) {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(p -> p.toString().endsWith(".java")).toList().stream();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean mentionsConstant(Path file) {
        try {
            return Files.readString(file).contains(CONSTANT);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}

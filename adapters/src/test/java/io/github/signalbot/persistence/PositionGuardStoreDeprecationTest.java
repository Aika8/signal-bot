package io.github.signalbot.persistence;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** {@code findAll} and {@code GuardRow} are unused since SB-013 and must be marked so (AUTO-20261127-1). */
class PositionGuardStoreDeprecationTest {

    @Test
    void findAllIsDeprecated() throws NoSuchMethodException {
        assertThat(PositionGuardStore.class.getMethod("findAll").isAnnotationPresent(Deprecated.class)).isTrue();
    }

    @Test
    void guardRowIsDeprecated() {
        assertThat(PositionGuardStore.GuardRow.class.isAnnotationPresent(Deprecated.class)).isTrue();
    }
}

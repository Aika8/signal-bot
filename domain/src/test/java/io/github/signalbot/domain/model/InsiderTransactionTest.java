package io.github.signalbot.domain.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InsiderTransactionTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    private static BigDecimal p(String v) {
        return new BigDecimal(v);
    }

    /** All fields valid; each override replaces one argument. */
    private static InsiderTransaction tx(Object[] args) {
        return new InsiderTransaction(
                (String) args[0], (String) args[1], (String) args[2], (String) args[3], (String) args[4],
                cast(args[5]), (String) args[6], (LocalDate) args[7], (String) args[8],
                (BigDecimal) args[9], (BigDecimal) args[10], (Character) args[11], (BigDecimal) args[12],
                (Boolean) args[13], (Boolean) args[14]);
    }

    @SuppressWarnings("unchecked")
    private static Set<InsiderRole> cast(Object o) {
        return (Set<InsiderRole>) o;
    }

    private static Object[] valid() {
        return new Object[]{
                "0000000000-26-000001", "0000000001", "ACME", "0000000002", "Doe Jane",
                Set.of(InsiderRole.OFFICER, InsiderRole.DIRECTOR), "CEO", DAY, "P",
                p("1000"), p("12.34"), 'A', p("5000"), true, false};
    }

    private static Object[] with(int index, Object value) {
        Object[] args = valid();
        args[index] = value;
        return args;
    }

    @Test
    void acceptsValidTransaction() {
        InsiderTransaction t = tx(valid());
        assertEquals("ACME", t.issuerTicker());
        assertEquals(p("12.34"), t.pricePerShare());
        assertEquals('A', t.acquiredDisposed());
        assertEquals(Set.of(InsiderRole.OFFICER, InsiderRole.DIRECTOR), t.roles());
    }

    @Test
    void acceptsNullOfficerTitleAndNullPrice() {
        InsiderTransaction gift = tx(with(10, null));
        assertNull(gift.pricePerShare());
        assertNull(tx(with(6, null)).officerTitle());
    }

    @Test
    void acceptsDisposedAndZeroShares() {
        assertEquals('D', tx(with(11, 'D')).acquiredDisposed());
        assertEquals(p("0"), tx(with(9, p("0"))).shares());
    }

    @Test
    void refusesNullInEveryRequiredField() {
        for (int i : new int[]{0, 1, 2, 3, 4, 5, 7, 8, 9, 12}) {
            int index = i;
            assertThrows(IllegalArgumentException.class, () -> tx(with(index, null)), "field " + index);
        }
    }

    @Test
    void refusesNullRole() {
        Set<InsiderRole> roles = new HashSet<>();
        roles.add(null);
        assertThrows(IllegalArgumentException.class, () -> tx(with(5, roles)));
    }

    @Test
    void refusesNegativeShares() {
        assertThrows(IllegalArgumentException.class, () -> tx(with(9, p("-1"))));
    }

    @Test
    void refusesNegativePrice() {
        assertThrows(IllegalArgumentException.class, () -> tx(with(10, p("-0.01"))));
    }

    @Test
    void refusesNegativeSharesOwnedAfter() {
        assertThrows(IllegalArgumentException.class, () -> tx(with(12, p("-1"))));
    }

    @Test
    void refusesAcquiredDisposedOtherThanAOrD() {
        for (char c : new char[]{'a', 'd', 'X', ' ', '\0'}) {
            char value = c;
            assertThrows(IllegalArgumentException.class, () -> tx(with(11, value)), "char " + (int) c);
        }
    }

    @Test
    void copiesRoles() {
        Set<InsiderRole> roles = new HashSet<>(Set.of(InsiderRole.DIRECTOR));
        InsiderTransaction t = tx(with(5, roles));
        roles.add(InsiderRole.OTHER);
        assertEquals(Set.of(InsiderRole.DIRECTOR), t.roles());
        assertThrows(UnsupportedOperationException.class, () -> t.roles().add(InsiderRole.OTHER));
    }
}

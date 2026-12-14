package io.github.signalbot.application.insider;

import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InsiderBuysTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    private static InsiderTransaction tx(String accession, String owner, String code, String shares, String price,
                                         char ad, boolean amendment) {
        return tx(accession, owner, DAY, code, shares, price, ad, amendment);
    }

    private static InsiderTransaction tx(String accession, String owner, LocalDate date, String code, String shares,
                                         String price, char ad, boolean amendment) {
        return new InsiderTransaction(accession, "0000000001", "ACME", owner, "Owner " + owner,
                Set.of(InsiderRole.DIRECTOR), null, date, code, new BigDecimal(shares),
                price == null ? null : new BigDecimal(price), ad, new BigDecimal("5000"), true, amendment);
    }

    private static InsiderTransaction buy(String accession, String owner, String shares, String price) {
        return tx(accession, owner, "P", shares, price, 'A', false);
    }

    @Test
    void keepsOnlyPurchaseCodeAcquiredWithPositivePriceAndShares() {
        InsiderTransaction p = buy("a1", "o1", "100", "10.50");
        List<InsiderTransaction> mixed = List.of(
                tx("a2", "o2", "S", "100", "10", 'D', false),
                p,
                tx("a3", "o3", "A", "100", "0", 'A', false),
                tx("a4", "o4", "M", "100", "5", 'A', false),
                tx("a5", "o5", "F", "100", "10", 'D', false),
                tx("a6", "o6", "G", "100", null, 'D', false),
                tx("a7", "o7", "P", "100", "10", 'D', false),
                tx("a8", "o8", "P", "100", null, 'A', false),
                tx("a9", "o9", "P", "100", "0", 'A', false),
                tx("a10", "o10", "P", "0", "10", 'A', false),
                tx("a11", "o11", "p", "100", "10", 'A', false));

        assertEquals(List.of(p), InsiderBuys.openMarketPurchases(mixed));
    }

    @Test
    void keepsInputOrderOfSeveralPurchases() {
        InsiderTransaction first = buy("a1", "o1", "100", "10");
        InsiderTransaction second = buy("a2", "o2", "200", "11");
        InsiderTransaction third = buy("a3", "o3", "300", "12");

        assertEquals(List.of(first, second, third),
                InsiderBuys.openMarketPurchases(List.of(first, second, third)));
    }

    @Test
    void amendmentReplacesOriginalWithSameOwnerDateAndShares() {
        InsiderTransaction original = buy("a1", "o1", "100", "10.00");
        InsiderTransaction other = buy("a2", "o2", "100", "10.00");
        InsiderTransaction amended = tx("a1-A", "o1", "P", "100.00", "10.25", 'A', true);

        List<InsiderTransaction> result = InsiderBuys.openMarketPurchases(List.of(original, other, amended));

        assertEquals(2, result.size());
        assertSame(amended, result.get(0));
        assertSame(other, result.get(1));
    }

    @Test
    void amendmentDoesNotReplaceTransactionWithOtherDateOrShares() {
        InsiderTransaction otherDate = tx("a1", "o1", DAY.minusDays(1), "P", "100", "10", 'A', false);
        InsiderTransaction otherShares = buy("a2", "o1", "150", "10");
        InsiderTransaction amended = tx("a3-A", "o1", "P", "100", "10", 'A', true);

        assertEquals(List.of(otherDate, otherShares, amended),
                InsiderBuys.openMarketPurchases(List.of(otherDate, otherShares, amended)));
    }

    @Test
    void amendmentThatIsNotAPurchaseRemovesTheOriginalPurchase() {
        InsiderTransaction original = buy("a1", "o1", "100", "10");
        InsiderTransaction corrected = tx("a1-A", "o1", "S", "100", "10", 'D', true);

        assertTrue(InsiderBuys.openMarketPurchases(List.of(original, corrected)).isEmpty());
    }

    @Test
    void lastOfSeveralAmendmentsWins() {
        InsiderTransaction original = buy("a1", "o1", "100", "10");
        InsiderTransaction firstAmendment = tx("a1-A", "o1", "P", "100", "11", 'A', true);
        InsiderTransaction secondAmendment = tx("a1-B", "o1", "P", "100", "12", 'A', true);

        assertEquals(List.of(secondAmendment),
                InsiderBuys.openMarketPurchases(List.of(original, firstAmendment, secondAmendment)));
    }

    @Test
    void emptyListGivesEmptyList() {
        assertTrue(InsiderBuys.openMarketPurchases(List.of()).isEmpty());
    }

    @Test
    void doesNotChangeTheInput() {
        List<InsiderTransaction> input = new ArrayList<>(List.of(
                buy("a1", "o1", "100", "10"), tx("a2", "o2", "S", "100", "10", 'D', false)));
        List<InsiderTransaction> copy = List.copyOf(input);

        InsiderBuys.openMarketPurchases(input);

        assertEquals(copy, input);
    }

    @Test
    void nullListOrNullElementIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> InsiderBuys.openMarketPurchases(null));
        assertThrows(IllegalArgumentException.class,
                () -> InsiderBuys.openMarketPurchases(Arrays.asList(buy("a1", "o1", "1", "1"), null)));
    }

    @Test
    void valueIsSharesTimesPrice() {
        assertEquals(0, new BigDecimal("1025.00").compareTo(
                InsiderBuys.valueUsd(buy("a1", "o1", "100", "10.25"))));
        assertEquals(new BigDecimal("37.0368"), InsiderBuys.valueUsd(buy("a2", "o2", "3", "12.3456")));
    }

    @Test
    void valueWithoutPriceOrTransactionIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> InsiderBuys.valueUsd(tx("a1", "o1", "G", "100", null, 'D', false)));
        assertThrows(IllegalArgumentException.class, () -> InsiderBuys.valueUsd(null));
    }
}

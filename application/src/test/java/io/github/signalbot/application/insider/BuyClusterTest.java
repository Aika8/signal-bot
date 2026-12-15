package io.github.signalbot.application.insider;

import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuyClusterTest {

    private static final int MIN_INSIDERS = 3;
    private static final int WINDOW_DAYS = 10;
    private static final LocalDate DAY_1 = LocalDate.of(2026, 11, 2);

    private static LocalDate day(int n) {
        return DAY_1.plusDays(n - 1L);
    }

    private static InsiderTransaction tx(String issuer, String owner, LocalDate date, String code, String shares,
                                         String price) {
        return new InsiderTransaction("acc-" + owner + "-" + date, issuer, "T" + issuer, owner, "Owner " + owner,
                Set.of(InsiderRole.DIRECTOR), null, date, code, new BigDecimal(shares),
                new BigDecimal(price), 'A', new BigDecimal("5000"), true, false);
    }

    private static InsiderTransaction buy(String owner, int day, String shares, String price) {
        return tx("0000000001", owner, day(day), "P", shares, price);
    }

    @Test
    void threeDifferentOwnersWithinTheWindowFormACluster() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("A", 1, "100", "10.00"),
                buy("B", 4, "50", "20.50"),
                buy("C", 10, "10", "3")), MIN_INSIDERS, WINDOW_DAYS);

        assertEquals(1, clusters.size());
        BuyCluster c = clusters.get(0);
        assertEquals("0000000001", c.issuerCik());
        assertEquals(List.of("A", "B", "C"), c.owners());
        assertEquals(0, new BigDecimal("2055.00").compareTo(c.totalUsd()));
        assertEquals(day(1), c.firstDate());
        assertEquals(day(10), c.lastDate());
    }

    @Test
    void afterAClusterTheNextWindowStartsAfterItSoNoPurchaseIsCountedTwice() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("A", 1, "1", "10"),
                buy("B", 2, "1", "10"),
                buy("C", 3, "1", "10"),
                buy("D", 4, "1", "10")), MIN_INSIDERS, WINDOW_DAYS);

        assertEquals(1, clusters.size());
        assertEquals(List.of("A", "B", "C", "D"), clusters.get(0).owners());
        assertEquals(day(1), clusters.get(0).firstDate());
        assertEquals(day(4), clusters.get(0).lastDate());
    }

    @Test
    void aRepeatedOwnerInsideAClusterDoesNotYieldASecondOverlappingCluster() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("A", 1, "1", "10"),
                buy("B", 2, "1", "10"),
                buy("A", 3, "1", "10"),
                buy("C", 4, "1", "10")), MIN_INSIDERS, WINDOW_DAYS);

        assertEquals(1, clusters.size());
        assertEquals(0, new BigDecimal("40").compareTo(clusters.get(0).totalUsd()));
    }

    @Test
    void theSameOwnerThreeTimesIsNotACluster() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("A", 1, "100", "10"),
                buy("A", 2, "100", "10"),
                buy("A", 3, "100", "10")), MIN_INSIDERS, WINDOW_DAYS);

        assertTrue(clusters.isEmpty());
    }

    @Test
    void aFourthBuyerOnDayTwelveStartsANewWindow() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("A", 1, "1", "10"),
                buy("B", 2, "1", "10"),
                buy("C", 3, "1", "10"),
                buy("D", 12, "1", "10"),
                buy("E", 13, "1", "10"),
                buy("F", 15, "1", "10")), MIN_INSIDERS, WINDOW_DAYS);

        assertEquals(2, clusters.size());
        assertEquals(List.of("A", "B", "C"), clusters.get(0).owners());
        assertEquals(day(3), clusters.get(0).lastDate());
        assertEquals(List.of("D", "E", "F"), clusters.get(1).owners());
        assertEquals(day(12), clusters.get(1).firstDate());
        assertEquals(day(15), clusters.get(1).lastDate());
    }

    @Test
    void aFourthBuyerOnDayTwelveAloneIsNoSecondCluster() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("A", 1, "1", "10"),
                buy("B", 2, "1", "10"),
                buy("C", 3, "1", "10"),
                buy("D", 12, "1", "10")), MIN_INSIDERS, WINDOW_DAYS);

        assertEquals(1, clusters.size());
        assertEquals(List.of("A", "B", "C"), clusters.get(0).owners());
    }

    @Test
    void theWindowCoversWindowDaysCalendarDaysBothEndsInclusive() {
        assertEquals(1, BuyCluster.find(List.of(
                buy("A", 1, "1", "10"), buy("B", 5, "1", "10"), buy("C", 10, "1", "10")),
                MIN_INSIDERS, WINDOW_DAYS).size());
        assertTrue(BuyCluster.find(List.of(
                buy("A", 1, "1", "10"), buy("B", 5, "1", "10"), buy("C", 11, "1", "10")),
                MIN_INSIDERS, WINDOW_DAYS).isEmpty());
    }

    @Test
    void aWindowThatFailsSlidesToTheNextPurchase() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("A", 1, "1", "10"),
                buy("B", 9, "1", "10"),
                buy("C", 11, "1", "10"),
                buy("D", 12, "1", "10")), MIN_INSIDERS, WINDOW_DAYS);

        assertEquals(1, clusters.size());
        assertEquals(List.of("B", "C", "D"), clusters.get(0).owners());
        assertEquals(day(9), clusters.get(0).firstDate());
    }

    @Test
    void aRepeatedOwnerCountsOnceAmongOwnersButEveryPurchaseCountsInTheTotal() {
        BuyCluster c = BuyCluster.find(List.of(
                buy("A", 1, "10", "1"),
                buy("B", 2, "10", "1"),
                buy("A", 3, "10", "1"),
                buy("C", 4, "10", "1")), MIN_INSIDERS, WINDOW_DAYS).get(0);

        assertEquals(List.of("A", "B", "C"), c.owners());
        assertEquals(0, new BigDecimal("40").compareTo(c.totalUsd()));
    }

    @Test
    void inputOrderDoesNotMatter() {
        List<BuyCluster> clusters = BuyCluster.find(List.of(
                buy("C", 3, "1", "10"),
                buy("A", 1, "1", "10"),
                buy("B", 2, "1", "10")), MIN_INSIDERS, WINDOW_DAYS);

        assertEquals(1, clusters.size());
        assertEquals(List.of("A", "B", "C"), clusters.get(0).owners());
        assertEquals(day(1), clusters.get(0).firstDate());
        assertEquals(day(3), clusters.get(0).lastDate());
    }

    @Test
    void onlyOpenMarketPurchasesCount() {
        assertTrue(BuyCluster.find(List.of(
                buy("A", 1, "1", "10"),
                buy("B", 2, "1", "10"),
                tx("0000000001", "C", day(3), "S", "1", "10")), MIN_INSIDERS, WINDOW_DAYS).isEmpty());
    }

    @Test
    void ownersOfDifferentIssuersDoNotMix() {
        assertTrue(BuyCluster.find(List.of(
                tx("0000000001", "A", day(1), "P", "1", "10"),
                tx("0000000001", "B", day(2), "P", "1", "10"),
                tx("0000000002", "C", day(3), "P", "1", "10")), MIN_INSIDERS, WINDOW_DAYS).isEmpty());
    }

    @Test
    void theParametersComeFromTheCaller() {
        List<InsiderTransaction> buys = List.of(buy("A", 1, "1", "10"), buy("B", 6, "1", "10"));

        assertEquals(1, BuyCluster.find(buys, 2, 6).size());
        assertTrue(BuyCluster.find(buys, 2, 5).isEmpty());
        assertTrue(BuyCluster.find(buys, 3, 30).isEmpty());
    }

    @Test
    void noPurchasesMeansNoClusters() {
        assertTrue(BuyCluster.find(List.of(), MIN_INSIDERS, WINDOW_DAYS).isEmpty());
    }

    @Test
    void refusesBadArguments() {
        assertThrows(IllegalArgumentException.class, () -> BuyCluster.find(null, MIN_INSIDERS, WINDOW_DAYS));
        assertThrows(IllegalArgumentException.class,
                () -> BuyCluster.find(Arrays.asList(buy("A", 1, "1", "10"), null), MIN_INSIDERS, WINDOW_DAYS));
        assertThrows(IllegalArgumentException.class, () -> BuyCluster.find(List.of(), 0, WINDOW_DAYS));
        assertThrows(IllegalArgumentException.class, () -> BuyCluster.find(List.of(), MIN_INSIDERS, 0));
    }
}

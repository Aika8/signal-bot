package io.github.signalbot.application.insider;

import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Same-key lots (issuer, owner, date, shares) under a Form 4/A: N amended lines replace the originals as a group. */
class InsiderBuysAmendmentLotsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 11, 20);

    private static InsiderTransaction buy(String accession, String owner, String shares, String price,
                                          boolean amendment) {
        return new InsiderTransaction(accession, "0000000001", "ACME", owner, "Owner " + owner,
                Set.of(InsiderRole.DIRECTOR), null, DAY, "P", new BigDecimal(shares), new BigDecimal(price),
                'A', new BigDecimal("5000"), true, amendment);
    }

    private static BigDecimal totalValue(List<InsiderTransaction> purchases) {
        return purchases.stream().map(InsiderBuys::valueUsd).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void formFourAThatRestatesTwoSameSizeLotsGivesTwoPurchases() {
        InsiderTransaction lot1 = buy("a1", "o1", "100", "10.00", false);
        InsiderTransaction lot2 = buy("a1", "o1", "100", "11.00", false);
        InsiderTransaction amended1 = buy("a1-A", "o1", "100", "10.50", true);
        InsiderTransaction amended2 = buy("a1-A", "o1", "100", "11.50", true);

        List<InsiderTransaction> result =
                InsiderBuys.openMarketPurchases(List.of(lot1, lot2, amended1, amended2));

        assertEquals(List.of(amended1, amended2), result);
        assertEquals(0, new BigDecimal("2200").compareTo(totalValue(result)));
    }

    @Test
    void amendedGroupTakesThePlaceOfTheFirstOriginalAndOtherRowsKeepTheirOrder() {
        InsiderTransaction lot1 = buy("a1", "o1", "100", "10", false);
        InsiderTransaction other = buy("a2", "o2", "300", "12", false);
        InsiderTransaction lot2 = buy("a1", "o1", "100", "11", false);
        InsiderTransaction amended1 = buy("a1-A", "o1", "100", "10.50", true);
        InsiderTransaction amended2 = buy("a1-A", "o1", "100", "11.50", true);

        assertEquals(List.of(amended1, amended2, other),
                InsiderBuys.openMarketPurchases(List.of(lot1, other, lot2, amended1, amended2)));
    }

    @Test
    void laterFormFourAReplacesTheGroupOfTheEarlierOne() {
        InsiderTransaction lot1 = buy("a1", "o1", "100", "10", false);
        InsiderTransaction lot2 = buy("a1", "o1", "100", "11", false);
        InsiderTransaction firstA1 = buy("a1-A", "o1", "100", "10.10", true);
        InsiderTransaction firstA2 = buy("a1-A", "o1", "100", "11.10", true);
        InsiderTransaction secondA1 = buy("a1-B", "o1", "100", "10.20", true);
        InsiderTransaction secondA2 = buy("a1-B", "o1", "100", "11.20", true);

        assertEquals(List.of(secondA1, secondA2), InsiderBuys.openMarketPurchases(
                List.of(lot1, lot2, firstA1, firstA2, secondA1, secondA2)));
    }

    @Test
    void sameKeyLotsWithoutAmendmentStayApart() {
        InsiderTransaction lot1 = buy("a1", "o1", "100", "10", false);
        InsiderTransaction lot2 = buy("a1", "o1", "100", "11", false);

        assertEquals(List.of(lot1, lot2), InsiderBuys.openMarketPurchases(List.of(lot1, lot2)));
    }
}

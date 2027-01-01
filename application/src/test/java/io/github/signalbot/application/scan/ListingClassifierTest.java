package io.github.signalbot.application.scan;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** D-017: which listings are common stock. The names are real rows of the Nasdaq symbol file of 2026-12-29. */
class ListingClassifierTest {

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "A|Agilent Technologies, Inc. Common Stock|COMMON_STOCK",
            "V|Visa Inc.|COMMON_STOCK",
            "T|AT&T Inc.|COMMON_STOCK",
            "BRK.B|Berkshire Hathaway Inc. New Common Stock|COMMON_STOCK",
            "GOOG|Alphabet Inc. - Class C Capital Stock|COMMON_STOCK",
            "SHOP|Shopify Inc. - Class A Subordinate Voting Shares|COMMON_STOCK",
            "ASML|ASML Holding N.V. - New York Registry Shares|COMMON_STOCK",
            "PFBC|Preferred Bank - Common Stock|COMMON_STOCK",
            "AMH|American Homes 4 Rent Common Shares of Beneficial Interest|COMMON_STOCK",
            "PINE|Alpine Income Property Trust, Inc. Common Stock|COMMON_STOCK",
            "FBRT|Franklin BSP Realty Trust, Inc. Common Stock|COMMON_STOCK",
            "BXMT|Blackstone Mortgage Trust, Inc. Common Stock|COMMON_STOCK",
            "PINS|Pinterest, Inc. Class A Common Stock|COMMON_STOCK",
            "BABA|Alibaba Group Holding Limited American Depositary Shares each representing eight Ordinary share"
                    + "|DEPOSITARY_RECEIPT",
            "KSPI|Joint Stock Company Kaspi.kz - American Depository Shares|DEPOSITARY_RECEIPT",
            "NBTX|Nanobiotix S.A. - ADSs|DEPOSITARY_RECEIPT",
            "RLX|RLX Technology Inc. American Depositary Shares, each representing the right to receive one (1) Class A"
                    + " ordinary share|DEPOSITARY_RECEIPT",
            "TSM|Taiwan Semiconductor Manufacturing Company Ltd.|DEPOSITARY_RECEIPT",
            "NVO|Novo Nordisk A/S Common Stock|DEPOSITARY_RECEIPT",
            "ARCC|Ares Capital Corporation - Closed End Fund|FUND",
            "BST|BlackRock Science and Technology Trust Common Shares of Beneficial Interest|FUND",
            "KOF|Coca Cola Femsa S.A.B. de C.V.  American Depositary Shares, each representing 10 Units (each Unit"
                    + " consists of 3 Series B Shares and 5 Series L Shares)|DEPOSITARY_RECEIPT",
            "ADSE|ADS-TEC ENERGY PLC - Ordinary Shares|COMMON_STOCK",
            "NRO|Neuberger Real Estate Securities Income Fund Inc. Common Stock|FUND",
            "SWZ|Total Return Securities Fund Common Stock|FUND",
            "BAR|GraniteShares Gold Trust Shares of Beneficial Interest|FUND",
            "BAC$L|Bank of America Corporation Non Cumulative Perpetual Conv Pfd Ser L|PREFERRED",
            "BPYPP|Brookfield Property Partners L.P. - 6.50% Class A Cumulative Redeemable Perpetual Preferred Units"
                    + "|PREFERRED",
            "BESS.W|Bimergen Energy Corporation Warrants, each share exercisable to purchase one share of Common Stock"
                    + "|WARRANT",
            "AIIA.R|AI Infrastructure Acquisition Corp. Rights, each entitling the holder to receive one-fifth (1/5) of"
                    + " one Class A Ordinary Share|RIGHT",
            "HAVAR|Harvard Ave Acquisition Corporation - Rights that convert on a 1/10th of 1 basis to Class A"
                    + " ordinary Shares|RIGHT",
            "GLED.U|GalaxyEdge Acquisition Corporation Units, each consisting of one Ordinary Share and one Unit part"
                    + "|UNIT",
            "WLKP|Westlake Chemical Partners LP Common Units representing limited partner interests|UNIT",
            "EMP|Entergy Mississippi, LLC First Mortgage Bonds, 4.90% Series Due October 1, 2066|NOTE",
            "DJP|iPath Bloomberg Commodity Index Total Return ETN|NOTE",
            "KBR.V|KBR, Inc. Common Stock When-Issued|WHEN_ISSUED"})
    void theNameSaysWhatItIs(String symbol, String name, ListingClass expected) {
        assertEquals(expected, ListingClassifier.classify(new ListedSecurity(symbol, name, false, false, "N")));
    }

    @Test
    void theFlagsWinOverTheName() {
        assertEquals(ListingClass.ETF, ListingClassifier.classify(
                new ListedSecurity("SPY", "Something Common Stock", true, false, "")));
        assertEquals(ListingClass.TEST_ISSUE, ListingClassifier.classify(
                new ListedSecurity("ZZZTX", "TXSE Test Stk 5 Common Stock", false, true, "")));
    }

    @Test
    void aSymbolTheFileDoesNotHaveIsNotCommonStock() {
        assertEquals(ListingClass.NOT_IN_SYMBOL_FILE, ListingClassifier.classify(null));
    }
}

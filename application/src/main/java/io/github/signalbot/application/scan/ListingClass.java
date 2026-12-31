package io.github.signalbot.application.scan;

/** What a listed symbol is; only {@link #COMMON_STOCK} may enter the market scan (D-017). */
public enum ListingClass {

    COMMON_STOCK("common stock"),
    DEPOSITARY_RECEIPT("depositary receipt (ADR/ADS)"),
    ETF("ETF"),
    FUND("closed-end fund or trust"),
    PREFERRED("preferred stock"),
    WARRANT("warrant"),
    RIGHT("right"),
    UNIT("unit"),
    NOTE("note, bond or ETN"),
    WHEN_ISSUED("when-issued line"),
    TEST_ISSUE("test issue"),
    NOT_IN_SYMBOL_FILE("not in the Nasdaq symbol file");

    private final String label;

    ListingClass(String label) {
        this.label = label;
    }

    /** Words for the operator. */
    public String label() {
        return label;
    }
}

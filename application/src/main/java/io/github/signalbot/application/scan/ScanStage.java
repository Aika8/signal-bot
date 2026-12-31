package io.github.signalbot.application.scan;

/** The stages of the market scan in order; a candidate's stage is where it stopped (D-017). */
public enum ScanStage {

    LISTING("not a common stock"),
    BARS("no usable daily bars"),
    PRICE("price too low"),
    TURNOVER("turnover too low"),
    ATR("ATR% out of range"),
    ONE_SHARE("one share does not fit 1R"),
    SECTOR("sector unknown"),
    COMPANY("second listing of a company"),
    TOP_OF_SECTOR("below the top of its sector"),
    SHORTLISTED("shortlisted");

    private final String label;

    ScanStage(String label) {
        this.label = label;
    }

    /** Words for the operator. */
    public String label() {
        return label;
    }
}

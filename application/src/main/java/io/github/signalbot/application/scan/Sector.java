package io.github.signalbot.application.scan;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * The 11 market sectors and the one table that maps Finnhub's {@code finnhubIndustry} label to them (D-017).
 *
 * <p>Finnhub gives an industry in its own words, not a sector. The labels below are the ones known when this was
 * written; they were not checked against a live answer (no key). A label missing here is never guessed: the company is
 * rejected with "unknown sector: &lt;label&gt;", the scan message lists such labels, and the fix is one more line here.
 *
 * <p>Two labels cover companies of two sectors and go to the one where most large ones belong: "Retail" (Amazon and
 * Home Depot, but also Walmart) → consumer discretionary, "Communications" (network equipment: Cisco, Arista) →
 * technology.
 */
public enum Sector {

    TECHNOLOGY("Technology", "Technology", "Semiconductors", "Communications", "Software", "Hardware"),
    COMMUNICATION_SERVICES("Communication services", "Media", "Telecommunication", "Telecommunications",
            "Entertainment"),
    CONSUMER_DISCRETIONARY("Consumer discretionary", "Retail", "Automobiles", "Auto Components",
            "Hotels, Restaurants & Leisure", "Leisure Products", "Textiles, Apparel & Luxury Goods",
            "Diversified Consumer Services", "Distributors", "Household Durables"),
    CONSUMER_STAPLES("Consumer staples", "Consumer products", "Food Products", "Beverages", "Tobacco",
            "Household Products", "Personal Products", "Food & Staples Retailing"),
    HEALTH_CARE("Health care", "Health Care", "Biotechnology", "Pharmaceuticals", "Life Sciences Tools & Services"),
    FINANCIALS("Financials", "Financial Services", "Banking", "Insurance"),
    INDUSTRIALS("Industrials", "Aerospace & Defense", "Airlines", "Building", "Commercial Services & Supplies",
            "Construction", "Electrical Equipment", "Industrial Conglomerates", "Logistics & Transportation",
            "Machinery", "Marine", "Professional Services", "Road & Rail", "Trading Companies & Distributors",
            "Transportation Infrastructure"),
    ENERGY("Energy", "Energy", "Oil & Gas"),
    MATERIALS("Materials", "Chemicals", "Metals & Mining", "Packaging", "Paper & Forest", "Construction Materials"),
    REAL_ESTATE("Real estate", "Real Estate"),
    UTILITIES("Utilities", "Utilities");

    private static final Map<String, Sector> BY_INDUSTRY = new HashMap<>();

    static {
        for (Sector sector : values()) {
            for (String industry : sector.industries) {
                BY_INDUSTRY.put(key(industry), sector);
            }
        }
    }

    private final String label;
    private final List<String> industries;

    Sector(String label, String... industries) {
        this.label = label;
        this.industries = List.of(industries);
    }

    /** The sector's name for the operator. */
    public String label() {
        return label;
    }

    /** The sector of a Finnhub industry label (case and outer spaces ignored); empty when the table has no such label. */
    public static Optional<Sector> ofIndustry(String industry) {
        return industry == null ? Optional.empty() : Optional.ofNullable(BY_INDUSTRY.get(key(industry)));
    }

    private static String key(String industry) {
        return industry.strip().toLowerCase(Locale.ROOT);
    }
}

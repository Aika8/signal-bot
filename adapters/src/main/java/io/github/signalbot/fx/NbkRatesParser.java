package io.github.signalbot.fx;

import io.github.signalbot.domain.port.SourceFailureException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Reads USD and EUR from the National Bank's {@code rates_all.xml}: {@code rss/channel/item} with {@code title} (the
 * currency), {@code pubDate} (the day the rate is for, {@code dd.MM.yyyy}), {@code description} (KZT for
 * {@code quant} units). Pure.
 *
 * <p>Anything unexpected throws {@link SourceFailureException} (D-001): malformed XML, any DTD, a missing or repeated
 * currency, a number that is not plain decimal, a rate or {@code quant} that is not above zero, a bad date, or two
 * dates in one reading. Other currencies are not looked at.
 */
public final class NbkRatesParser {

    static final String SOURCE = "nbk";
    /** Scale of the rate columns (V10: {@code NUMERIC(20, 6)}), so the rate used is the rate stored. */
    static final int RATE_SCALE = 6;
    private static final Pattern DECIMAL = Pattern.compile("\\d{1,9}(\\.\\d{1,9})?");
    private static final Pattern UNITS = Pattern.compile("\\d{1,9}");
    private static final DateTimeFormatter DATE =
            DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT);

    private record Rate(BigDecimal kzt, LocalDate date) {
    }

    private NbkRatesParser() {
    }

    public static FxSnapshot parse(byte[] xml) {
        if (xml == null || xml.length == 0) {
            throw new SourceFailureException(SOURCE, "empty response");
        }
        Element root = root(xml);
        if (!"rss".equals(root.getTagName())) {
            throw new SourceFailureException(SOURCE, "unexpected root element " + root.getTagName() + ", not rss");
        }
        List<Element> items = new ArrayList<>();
        for (Element channel : children(root, "channel")) {
            items.addAll(children(channel, "item"));
        }
        Rate usd = rate(items, "USD");
        Rate eur = rate(items, "EUR");
        if (!usd.date().equals(eur.date())) {
            throw new SourceFailureException(SOURCE,
                    "USD is for " + usd.date() + " but EUR for " + eur.date() + "; not one set of rates");
        }
        return new FxSnapshot(usd.kzt(), eur.kzt(), usd.date(), FxSnapshot.NBK);
    }

    private static Rate rate(List<Element> items, String currency) {
        List<Element> found = items.stream().filter(i -> currency.equals(text(i, "title", currency))).toList();
        if (found.size() != 1) {
            throw new SourceFailureException(SOURCE, "expected one " + currency + " rate, found " + found.size());
        }
        Element item = found.get(0);
        BigDecimal kzt = positive(item, "description", DECIMAL, currency);
        BigDecimal units = positive(item, "quant", UNITS, currency);
        BigDecimal perUnit = kzt.divide(units, RATE_SCALE, RoundingMode.HALF_UP);
        if (perUnit.signum() <= 0) {
            throw new SourceFailureException(SOURCE, currency + " rate rounds to zero");
        }
        String date = text(item, "pubDate", currency);
        try {
            return new Rate(perUnit, LocalDate.parse(date, DATE));
        } catch (DateTimeParseException e) {
            throw new SourceFailureException(SOURCE, currency + " pubDate is '" + date + "', not dd.MM.yyyy", e);
        }
    }

    private static BigDecimal positive(Element item, String name, Pattern format, String currency) {
        String value = text(item, name, currency);
        if (!format.matcher(value).matches() || new BigDecimal(value).signum() <= 0) {
            throw new SourceFailureException(SOURCE,
                    currency + " " + name + " is '" + value + "', not a number above zero");
        }
        return new BigDecimal(value);
    }

    private static String text(Element item, String name, String currency) {
        List<Element> found = children(item, name);
        if (found.size() != 1) {
            throw new SourceFailureException(SOURCE,
                    "an item has " + found.size() + " <" + name + "> elements while looking for " + currency);
        }
        return found.get(0).getTextContent().trim();
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && name.equals(e.getTagName())) {
                out.add(e);
            }
        }
        return out;
    }

    /** As {@code Form4Parser}: no DTD at all, so no external entity and no entity expansion. */
    private static Element root(byte[] xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setExpandEntityReferences(false);
            factory.setXIncludeAware(false);
            factory.setNamespaceAware(false);
            return factory.newDocumentBuilder().parse(new InputSource(new ByteArrayInputStream(xml)))
                    .getDocumentElement();
        } catch (SAXException | IOException e) {
            throw new SourceFailureException(SOURCE, "malformed XML: " + e.getMessage(), e);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("XML parser cannot be configured securely", e);
        }
    }
}

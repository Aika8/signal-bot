package io.github.signalbot.edgar;

import io.github.signalbot.domain.model.InsiderRole;
import io.github.signalbot.domain.model.InsiderTransaction;
import io.github.signalbot.domain.port.SourceFailureException;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Parses the XML of an SEC Form 4 (or 4/A) into {@link InsiderTransaction}s, one per
 * {@code nonDerivativeTransaction}. Pure. A filing without non-derivative transactions gives an empty list;
 * malformed XML, a document type other than {@code 4}/{@code 4/A}, or a missing required element throws
 * {@link SourceFailureException} naming the element. {@code transactionPricePerShare} is optional (a gift has
 * no price; a price given only as a {@code footnoteId} is null too). DTDs are refused.
 *
 * <p>Only the {@code nonDerivativeTable} is read: the {@code derivativeTable} (options, warrants, their exercise)
 * and {@code nonDerivativeHolding} rows (a holding with no transaction) give no result.
 *
 * <p><b>Several reporting owners.</b> A joint filing reports the same transactions once for all of its owners
 * (typically one person plus the trust or fund they control). Each transaction is therefore emitted <b>once</b>,
 * attributed to the <b>first</b> {@code reportingOwner} (its CIK and name), with the roles of <b>all</b> owners
 * merged and the first non-blank {@code officerTitle}. Emitting one transaction per owner would count the same
 * purchase as several different buyers for R4. See DECISIONS.md, SB-402 and SB-403.
 */
public class Form4Parser {

    static final String SOURCE = "edgar";

    public List<InsiderTransaction> parse(String accessionNumber, String xml) {
        if (xml == null || xml.isBlank()) {
            throw new SourceFailureException(SOURCE, "empty Form 4 document " + accessionNumber);
        }
        Element root = parseXml(accessionNumber, xml).getDocumentElement();

        String documentType = text(root, accessionNumber, "documentType");
        boolean amendment;
        if (documentType.equals("4")) {
            amendment = false;
        } else if (documentType.equals("4/A")) {
            amendment = true;
        } else {
            throw new SourceFailureException(SOURCE,
                    "documentType '" + documentType + "' is not 4 or 4/A in " + accessionNumber);
        }

        String issuerCik = text(root, accessionNumber, "issuer", "issuerCik");
        String ticker = text(root, accessionNumber, "issuer", "issuerTradingSymbol");
        Element owner = child(root, accessionNumber, "reportingOwner");
        String ownerCik = text(owner, accessionNumber, "reportingOwnerId", "rptOwnerCik");
        String ownerName = text(owner, accessionNumber, "reportingOwnerId", "rptOwnerName");
        Set<InsiderRole> roles = EnumSet.noneOf(InsiderRole.class);
        String officerTitle = null;
        for (Element reportingOwner : children(root, "reportingOwner")) {
            Element relationship = child(reportingOwner, accessionNumber, "reportingOwnerRelationship");
            addRole(roles, relationship, accessionNumber, "isDirector", InsiderRole.DIRECTOR);
            addRole(roles, relationship, accessionNumber, "isOfficer", InsiderRole.OFFICER);
            addRole(roles, relationship, accessionNumber, "isTenPercentOwner", InsiderRole.TEN_PERCENT_OWNER);
            addRole(roles, relationship, accessionNumber, "isOther", InsiderRole.OTHER);
            if (officerTitle == null) {
                officerTitle = optionalText(relationship, "officerTitle");
            }
        }

        List<InsiderTransaction> result = new ArrayList<>();
        Element table = optionalChild(root, "nonDerivativeTable");
        if (table == null) {
            return result;
        }
        for (Element tx : children(table, "nonDerivativeTransaction")) {
            String priceText = optionalText(tx, "transactionAmounts", "transactionPricePerShare", "value");
            try {
                result.add(new InsiderTransaction(
                        accessionNumber,
                        issuerCik,
                        ticker,
                        ownerCik,
                        ownerName,
                        roles,
                        officerTitle,
                        date(tx, accessionNumber, "transactionDate", "value"),
                        text(tx, accessionNumber, "transactionCoding", "transactionCode"),
                        decimal(tx, accessionNumber, "transactionAmounts", "transactionShares", "value"),
                        priceText == null ? null : toDecimal(priceText, accessionNumber, "transactionPricePerShare"),
                        acquiredDisposed(tx, accessionNumber),
                        decimal(tx, accessionNumber,
                                "postTransactionAmounts", "sharesOwnedFollowingTransaction", "value"),
                        direct(tx, accessionNumber),
                        amendment));
            } catch (IllegalArgumentException e) {
                throw new SourceFailureException(SOURCE,
                        "invalid nonDerivativeTransaction in " + accessionNumber + ": " + e.getMessage(), e);
            }
        }
        return result;
    }

    private static Document parseXml(String accessionNumber, String xml) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
            factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
            factory.setExpandEntityReferences(false);
            factory.setXIncludeAware(false);
            factory.setNamespaceAware(false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            return builder.parse(new InputSource(new StringReader(xml)));
        } catch (SAXException | IOException e) {
            throw new SourceFailureException(SOURCE,
                    "malformed Form 4 XML in " + accessionNumber + ": " + e.getMessage(), e);
        } catch (ParserConfigurationException e) {
            throw new IllegalStateException("XML parser cannot be configured securely", e);
        }
    }

    private static void addRole(Set<InsiderRole> roles, Element relationship, String accessionNumber,
                                String element, InsiderRole role) {
        String value = optionalText(relationship, element);
        if (value == null) {
            return;
        }
        switch (value.toLowerCase()) {
            case "1", "true" -> roles.add(role);
            case "0", "false" -> { }
            default -> throw new SourceFailureException(SOURCE,
                    element + " is '" + value + "', not 1/0/true/false, in " + accessionNumber);
        }
    }

    private static char acquiredDisposed(Element tx, String accessionNumber) {
        String value = text(tx, accessionNumber,
                "transactionAmounts", "transactionAcquiredDisposedCode", "value");
        if (!value.equals("A") && !value.equals("D")) {
            throw new SourceFailureException(SOURCE,
                    "transactionAcquiredDisposedCode is '" + value + "', not A or D, in " + accessionNumber);
        }
        return value.charAt(0);
    }

    private static boolean direct(Element tx, String accessionNumber) {
        String value = text(tx, accessionNumber,
                "ownershipNature", "directOrIndirectOwnership", "value");
        return switch (value) {
            case "D" -> true;
            case "I" -> false;
            default -> throw new SourceFailureException(SOURCE,
                    "directOrIndirectOwnership is '" + value + "', not D or I, in " + accessionNumber);
        };
    }

    private static LocalDate date(Element parent, String accessionNumber, String... path) {
        String value = text(parent, accessionNumber, path);
        try {
            // EDGAR may append a time-zone offset (e.g. 2026-12-01-05:00); the date is the first 10 characters.
            return LocalDate.parse(value.length() > 10 ? value.substring(0, 10) : value);
        } catch (DateTimeParseException e) {
            throw new SourceFailureException(SOURCE,
                    path[0] + " is not a date ('" + value + "') in " + accessionNumber, e);
        }
    }

    private static BigDecimal decimal(Element parent, String accessionNumber, String... path) {
        return toDecimal(text(parent, accessionNumber, path), accessionNumber, path[path.length - 2]);
    }

    private static BigDecimal toDecimal(String value, String accessionNumber, String element) {
        try {
            return new BigDecimal(value);
        } catch (NumberFormatException e) {
            throw new SourceFailureException(SOURCE,
                    element + " is not a number ('" + value + "') in " + accessionNumber, e);
        }
    }

    /** Required, non-blank text at {@code path}; throws naming the missing element. */
    private static String text(Element parent, String accessionNumber, String... path) {
        String value = optionalText(parent, path);
        if (value == null) {
            throw new SourceFailureException(SOURCE,
                    "missing element " + String.join("/", path) + " in " + accessionNumber);
        }
        return value;
    }

    /** Trimmed text at {@code path}, or null if an element on the path is absent or the text is blank. */
    private static String optionalText(Element parent, String... path) {
        Element current = parent;
        for (String name : path) {
            current = optionalChild(current, name);
            if (current == null) {
                return null;
            }
        }
        String value = current.getTextContent().trim();
        return value.isEmpty() ? null : value;
    }

    private static Element child(Element parent, String accessionNumber, String name) {
        Element child = optionalChild(parent, name);
        if (child == null) {
            throw new SourceFailureException(SOURCE, "missing element " + name + " in " + accessionNumber);
        }
        return child;
    }

    private static Element optionalChild(Element parent, String name) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getTagName().equals(name)) {
                return e;
            }
        }
        return null;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> result = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getTagName().equals(name)) {
                result.add(e);
            }
        }
        return result;
    }
}

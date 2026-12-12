package io.github.signalbot.file;

import io.github.signalbot.config.PortfolioProperties;
import io.github.signalbot.domain.model.Ccy;
import io.github.signalbot.domain.model.Portfolio;
import io.github.signalbot.domain.model.Position;
import io.github.signalbot.domain.model.Venue;
import io.github.signalbot.domain.port.PortfolioReader;
import io.github.signalbot.domain.port.SourceFailureException;
import io.github.signalbot.file.FileDocument.FilePortfolio;
import io.github.signalbot.file.FileDocument.FilePosition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Reads the portfolio from a hand-edited YAML file. Active when portfolio.source=file. */
@Component
@ConditionalOnProperty(prefix = "signalbot.portfolio", name = "source", havingValue = "file")
public class FilePortfolioReader implements PortfolioReader {

    private final AccountFileLoader loader;

    public FilePortfolioReader(AccountFileLoader loader) {
        this.loader = loader;
    }

    @Override
    public Portfolio read() {
        FilePortfolio p = loader.load().portfolio();
        if (p == null) {
            throw new SourceFailureException(AccountFileLoader.SOURCE, "'portfolio' section is missing");
        }
        if (p.totalValueKzt() == null) {
            throw new SourceFailureException(AccountFileLoader.SOURCE, "'portfolio.totalValueKzt' is missing");
        }
        List<FilePosition> filePositions = p.positions() == null ? List.of() : p.positions();
        List<Position> positions = IntStream.range(0, filePositions.size())
                .mapToObj(i -> toPosition(filePositions.get(i), i))
                .toList();
        rejectDuplicates(positions);
        Map<Ccy, BigDecimal> fxRates = p.fxRates() == null ? Map.of()
                : p.fxRates().entrySet().stream()
                        .collect(Collectors.toMap(e -> fxCurrency(e.getKey()), FilePortfolioReader::fxRate));
        return new Portfolio(positions, p.totalValueKzt(), fxRates, p.asOf() != null ? p.asOf() : Instant.now());
    }

    /** A misspelled currency key in the hand-edited fxRates is a malformed source (D-001), not a raw IAE. */
    private static Ccy fxCurrency(String key) {
        for (Ccy ccy : Ccy.values()) {
            if (ccy.name().equals(key)) {
                return ccy;
            }
        }
        throw new SourceFailureException(AccountFileLoader.SOURCE,
                "'portfolio.fxRates' has an unknown currency " + key);
    }

    /** An fxRates entry with no value in the hand-edited file is a malformed source (D-001), not a raw NPE. */
    private static BigDecimal fxRate(Map.Entry<String, BigDecimal> entry) {
        if (entry.getValue() == null) {
            throw new SourceFailureException(AccountFileLoader.SOURCE,
                    "'portfolio.fxRates' has no rate for " + entry.getKey());
        }
        return entry.getValue();
    }

    /** Every consumer looks a symbol up with findFirst, so a second line for the same symbol would be invisible (D-001). */
    private static void rejectDuplicates(List<Position> positions) {
        Set<String> seen = new HashSet<>();
        for (Position position : positions) {
            if (!seen.add(position.secCode())) {
                throw new SourceFailureException(AccountFileLoader.SOURCE,
                        "'positions[]' lists " + position.secCode() + " twice");
            }
        }
    }

    private static Position toPosition(FilePosition f, int index) {
        if (f == null) {
            throw new SourceFailureException(AccountFileLoader.SOURCE, "'positions[]' has an empty entry");
        }
        if (f.secCode() == null || f.secCode().isBlank()) {
            throw new SourceFailureException(AccountFileLoader.SOURCE,
                    "'positions[].secCode' is missing or blank at index " + index);
        }
        if (f.quantity() == null || f.quantity().signum() <= 0) {
            throw new SourceFailureException(AccountFileLoader.SOURCE,
                    "'positions[].quantity' is missing or not positive for " + f.secCode());
        }
        if (f.avgEntryPrice() == null) {
            throw new SourceFailureException(AccountFileLoader.SOURCE,
                    "'positions[].avgEntryPrice' is missing for " + f.secCode());
        }
        Venue venue = enumField(Venue.class, f.venue(), "venue", f.secCode());
        Ccy priceCurrency = enumField(Ccy.class, f.priceCurrency(), "priceCurrency", f.secCode());
        return new Position(f.secCode(), f.isin(), venue, f.quantity(), f.available(),
                f.avgEntryPrice(), f.lastPrice(), priceCurrency, f.marketValueKzt(),
                f.unrealizedPnl(), f.unrealizedPnlPct(), f.hasTakeProfit(), f.hasStopLoss(), f.openedAt());
    }

    /** A missing or misspelled enum value in the hand-edited file is a malformed source (D-001), not a raw NPE/IAE. */
    private static <E extends Enum<E>> E enumField(Class<E> type, String value, String field, String secCode) {
        if (value != null) {
            for (E constant : type.getEnumConstants()) {
                if (constant.name().equals(value)) {
                    return constant;
                }
            }
        }
        throw new SourceFailureException(AccountFileLoader.SOURCE,
                "'positions[]." + field + "' is missing or unknown for " + secCode);
    }
}

package io.github.signalbot.scan;

import io.github.signalbot.application.scan.ListingClass;
import io.github.signalbot.application.scan.ScanCandidate;
import io.github.signalbot.application.scan.ScanStage;
import io.github.signalbot.application.scan.Sector;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** The operator's message about a finished scan: how many stopped where, then the shortlist by sector. Pure. */
final class ScanMessage {

    private static final BigDecimal MILLION = BigDecimal.valueOf(1_000_000);
    private static final BigDecimal BILLION = BigDecimal.valueOf(1_000_000_000);

    private ScanMessage() {
    }

    static String format(ScanRun run) {
        if (run.status() != ScanStatus.DONE) {
            return "Market scan FAILED: " + run.reason() + "\nNo shortlist was made.";
        }
        ScanRun.Result result = run.result();
        Map<ScanStage, Integer> counts = result.counts();
        StringBuilder sb = new StringBuilder("Market scan, close of ").append(result.session()).append('\n')
                .append(result.listed()).append(" listed symbols, ")
                .append(result.candidates().size()).append(" common stocks\n\nStopped at:\n");
        for (ScanStage stage : ScanStage.values()) {
            if (stage != ScanStage.SHORTLISTED) {
                sb.append("- ").append(stage.label()).append(": ").append(counts.get(stage));
                if (stage == ScanStage.LISTING) {
                    sb.append(excluded(result.excluded()));
                }
                sb.append('\n');
            }
        }
        String unknown = result.candidates().stream()
                .filter(c -> c.stage() == ScanStage.SECTOR)
                .map(c -> c.symbol() + " (" + c.reason() + ")")
                .collect(Collectors.toCollection(TreeSet::new))
                .stream().collect(Collectors.joining(", "));
        if (!unknown.isEmpty()) {
            sb.append("\nWithout a sector: ").append(unknown).append('\n');
        }
        List<ScanCandidate> shortlist = run.shortlist();
        sb.append("\nShortlist: ").append(shortlist.size()).append('\n');
        for (Sector sector : Sector.values()) {
            List<ScanCandidate> ofSector = shortlist.stream().filter(c -> c.sector() == sector).toList();
            if (!ofSector.isEmpty()) {
                sb.append('\n').append(sector.label()).append('\n');
                ofSector.forEach(c -> sb.append(line(c)).append('\n'));
            }
        }
        return sb.toString().stripTrailing();
    }

    private static String line(ScanCandidate c) {
        return c.symbol() + " " + c.close().setScale(2, RoundingMode.HALF_UP).toPlainString() + " USD, ATR "
                + c.atrPct().toPlainString() + " %, " + turnover(c.turnoverUsd()) + "/day, " + c.quantity()
                + (c.quantity() == 1 ? " share" : " shares");
    }

    private static String turnover(BigDecimal usd) {
        return usd.compareTo(BILLION) >= 0
                ? usd.divide(BILLION, 1, RoundingMode.HALF_UP).toPlainString() + " B USD"
                : usd.divide(MILLION, 0, RoundingMode.HALF_UP).toPlainString() + " M USD";
    }

    private static String excluded(Map<ListingClass, Integer> excluded) {
        return excluded.isEmpty() ? "" : excluded.entrySet().stream()
                .sorted(Map.Entry.<ListingClass, Integer>comparingByValue(Comparator.reverseOrder())
                        .thenComparing(Map.Entry.comparingByKey()))
                .map(e -> e.getKey().label() + " " + e.getValue())
                .collect(Collectors.joining(", ", " (", ")"));
    }
}

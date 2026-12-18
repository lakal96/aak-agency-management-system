package lk.aak.agency.stocksnap;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/** What goes over the API for stock snapshots. */
public final class StockSnapDtos {

    private StockSnapDtos() { }

    // ---- from the connector
    public record SnapLine(String productName, Long packs, Double sellingPrice, Double costPrice) { }

    public record SnapshotIn(String scope, LocalDate asOfDate, String sourceScreen, Long totalPacks, Double totalSelling, Double totalCost, List<SnapLine> lines) { }

    public record VehicleFlags(String vehicle, boolean loading, boolean reservation, boolean unloading, boolean rdSales) { }

    public record DayIn(LocalDate forDate, boolean dayEnd, List<VehicleFlags> vehicles) { }

    // ---- to the page
    public record LineOut(String productName, long packs, Double sellingPrice, Double costPrice) { }

    public record SnapshotOut(Long id, String scope, LocalDateTime takenAt, LocalDate asOfDate, String sourceScreen, long totalPacks, Double totalSelling, Double totalCost,
                              String status, String note, Long deltaPacks, long ageMinutes, boolean stale, List<LineOut> lines) { }

    /** the newest good reading of one place, with how old it is */
    public record ScopeOut(String scope, SnapshotOut latest, String latestStatus, long openDifferences) { }

    public record DifferenceOut(Long id, LocalDateTime foundAt, String scope, String kind, String what, String expected, String found, Long snapshotId,
                                String status, String explainedBy, String explanation, LocalDateTime closedAt) { }

    public record DayOut(LocalDate forDate, String vehicle, boolean loading, boolean reservation, boolean unloading, boolean rdSales, boolean dayEnd, LocalDateTime readAt) { }

    public record Explain(String status, String explanation) { }

    public record Overview(List<ScopeOut> scopes, long openDifferences) { }
}

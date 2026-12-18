package lk.aak.agency.stocksnap;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** One reading of one place's stock (Main Stores or a lorry) from one Connect Plus screen, at one time. Never edited afterwards. */
@Entity
@Table(name = "stock_snapshot")
public class StockSnapshot {

    public static final String OK = "OK";
    public static final String PARTIAL = "PARTIAL";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 40)
    private String scope;

    @Column(name = "taken_at", nullable = false)
    private LocalDateTime takenAt = BusinessTime.now();

    @Column(name = "as_of_date", nullable = false)
    private LocalDate asOfDate;

    @Column(name = "source_screen", nullable = false, length = 80)
    private String sourceScreen;

    @Column(name = "total_packs", nullable = false)
    private long totalPacks;

    @Column(name = "total_selling", precision = 16, scale = 2)
    private BigDecimal totalSelling;

    @Column(name = "total_cost", precision = 16, scale = 2)
    private BigDecimal totalCost;

    @Column(nullable = false, length = 10)
    private String status;

    @Column(length = 300)
    private String note;

    @Column(name = "previous_id")
    private Long previousId;

    @Column(name = "delta_packs")
    private Long deltaPacks;

    @OneToMany(mappedBy = "snapshot", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<StockSnapshotLine> lines = new ArrayList<>();

    protected StockSnapshot() { }

    StockSnapshot(String scope, LocalDate asOfDate, String sourceScreen, long totalPacks, BigDecimal totalSelling, BigDecimal totalCost, String status, String note, Long previousId, Long deltaPacks) {
        this.scope = scope;
        this.asOfDate = asOfDate;
        this.sourceScreen = sourceScreen;
        this.totalPacks = totalPacks;
        this.totalSelling = totalSelling;
        this.totalCost = totalCost;
        this.status = status;
        this.note = note;
        this.previousId = previousId;
        this.deltaPacks = deltaPacks;
    }

    StockSnapshotLine addLine(String name, long packs, BigDecimal selling, BigDecimal cost) {
        StockSnapshotLine l = new StockSnapshotLine(this, name, packs, selling, cost);
        lines.add(l);
        return l;
    }

    public Long getId() { return id; }
    public String getScope() { return scope; }
    public LocalDateTime getTakenAt() { return takenAt; }
    public LocalDate getAsOfDate() { return asOfDate; }
    public String getSourceScreen() { return sourceScreen; }
    public long getTotalPacks() { return totalPacks; }
    public BigDecimal getTotalSelling() { return totalSelling; }
    public BigDecimal getTotalCost() { return totalCost; }
    public String getStatus() { return status; }
    public String getNote() { return note; }
    public Long getPreviousId() { return previousId; }
    public Long getDeltaPacks() { return deltaPacks; }
    public List<StockSnapshotLine> getLines() { return lines; }
}

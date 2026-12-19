package lk.aak.agency.stocksnap;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.time.LocalDateTime;

/** Something that does not add up between our copy and Connect Plus (or inside one reading). Stays on the "needs a look" list until a person explains or fixes it. */
@Entity
@Table(name = "stock_difference")
public class StockDifference {

    public static final String OPEN = "OPEN";
    public static final String EXPLAINED = "EXPLAINED";
    public static final String FIXED = "FIXED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "found_at", nullable = false)
    private LocalDateTime foundAt = BusinessTime.now();

    @Column(nullable = false, length = 40) private String scope;
    @Column(nullable = false, length = 30) private String kind;
    @Column(nullable = false, length = 300) private String what;
    @Column(length = 100) private String expected;
    @Column(length = 100) private String found;
    @Column(name = "snapshot_id") private Long snapshotId;
    @Column(nullable = false, length = 10) private String status = OPEN;
    @Column(name = "explained_by", length = 100) private String explainedBy;
    @Column(length = 300) private String explanation;
    @Column(name = "closed_at") private LocalDateTime closedAt;

    protected StockDifference() { }

    StockDifference(String scope, String kind, String what, String expected, String found, Long snapshotId) {
        this.scope = scope; this.kind = kind; this.what = what.substring(0, Math.min(300, what.length()));
        this.expected = expected; this.found = found; this.snapshotId = snapshotId;
    }

    void close(String status, String by, String explanation) {
        this.status = status; this.explainedBy = by;
        this.explanation = explanation == null ? null : explanation.substring(0, Math.min(300, explanation.length()));
        this.closedAt = BusinessTime.now();
    }

    public Long getId() { return id; }
    public LocalDateTime getFoundAt() { return foundAt; }
    public String getScope() { return scope; }
    public String getKind() { return kind; }
    public String getWhat() { return what; }
    public String getExpected() { return expected; }
    public String getFound() { return found; }
    public Long getSnapshotId() { return snapshotId; }
    public String getStatus() { return status; }
    public String getExplainedBy() { return explainedBy; }
    public String getExplanation() { return explanation; }
    public LocalDateTime getClosedAt() { return closedAt; }
}

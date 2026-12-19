package lk.aak.agency.connector;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** A request to load a lorry for a day. NEW -> APPROVED (a checker fixed the quantities) -> SAVED (the connector saved it in Connect Plus), or CANCELLED. */
@Entity
@Table(name = "load_request")
public class LoadRequest {

    public static final String NEW = "NEW";
    public static final String APPROVED = "APPROVED";
    public static final String SAVED = "SAVED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "vehicle_code", nullable = false, length = 60)
    private String vehicleCode;

    @Column(name = "for_date", nullable = false)
    private LocalDate forDate;

    @Column(name = "requested_by", nullable = false, length = 100)
    private String requestedBy;

    @Column(nullable = false, length = 20)
    private String source;

    @Column(name = "counted_total")
    private Integer countedTotal;

    @Column(name = "source_ref", nullable = false, length = 60)
    private String sourceRef = "";

    @Column(nullable = false, length = 12)
    private String status = NEW;

    @Column(name = "approved_by", length = 100)
    private String approvedBy;

    @Column(name = "approved_login", length = 100)
    private String approvedLogin;

    @Column(name = "approved_at")
    private LocalDateTime approvedAt;

    @Column(name = "approval_hash", length = 64)
    private String approvalHash;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = BusinessTime.now();

    @Column(name = "updated_at", nullable = false)
    private LocalDateTime updatedAt = BusinessTime.now();

    @OneToMany(mappedBy = "request", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo ASC")
    private List<LoadRequestLine> lines = new ArrayList<>();

    protected LoadRequest() { }

    LoadRequest(String vehicleCode, LocalDate forDate, String requestedBy, String source, String sourceRef) {
        this.vehicleCode = vehicleCode;
        this.forDate = forDate;
        this.requestedBy = requestedBy;
        this.source = source;
        this.sourceRef = sourceRef == null ? "" : sourceRef;
    }

    LoadRequestLine addLine(String name, int asked, Integer onLorry) {
        LoadRequestLine line = new LoadRequestLine(this, lines.size() + 1, name, asked, onLorry);
        lines.add(line);
        return line;
    }

    void clearLines() { lines.clear(); }

    void approve(String name, String login, String hash) {
        this.status = APPROVED;
        this.approvedBy = name;
        this.approvedLogin = login;
        this.approvedAt = BusinessTime.now();
        this.approvalHash = hash;
        touch();
    }

    void reopen() {
        this.status = NEW;
        this.approvedBy = null;
        this.approvedLogin = null;
        this.approvedAt = null;
        this.approvalHash = null;
        touch();
    }

    void markSaved() { this.status = SAVED; touch(); }
    void cancel() { this.status = CANCELLED; touch(); }

    public static final String UNLOAD_SOURCE = "unload";
    /** an evening unload of one lorry: the lines come from the Connect Plus screen, the person only says how many packs they counted */
    public boolean isUnload() { return UNLOAD_SOURCE.equals(source); }
    public static final String RD_SALES_SOURCE = "rdsales";
    /** RD sales of one lorry and day: the connector reads the tablet bills first, a person looks at them and approves what was read */
    public boolean isRdSales() { return RD_SALES_SOURCE.equals(source); }
    public static final String DAY_END_SOURCE = "dayend";
    /** Day End of one TERRITORY and day (the vehicle code holds the territory name): the connector reads the lorries' work status first */
    public boolean isDayEnd() { return DAY_END_SOURCE.equals(source); }
    /** a real load of stock onto a lorry (not a reservation, an unload, RD sales or Day End) */
    public boolean isLoad() { return !isReservation() && !isUnload() && !isRdSales() && !isDayEnd(); }
    void setCountedTotal(Integer n) { this.countedTotal = n; touch(); }
    public Integer getCountedTotal() { return countedTotal; }

    public static final String RESERVATION_VEHICLE = "RESERVATION";
    public static final String RESERVATION_SOURCE = "reservation";
    /** the daily stock reservation (one for all four pre-sales lorries) travels as a request without product lines */
    public boolean isReservation() { return RESERVATION_SOURCE.equals(source); }
    void touch() { this.updatedAt = BusinessTime.now(); }

    public Long getId() { return id; }
    public String getVehicleCode() { return vehicleCode; }
    public LocalDate getForDate() { return forDate; }
    public String getRequestedBy() { return requestedBy; }
    public String getSource() { return source; }
    public String getSourceRef() { return sourceRef; }
    public String getStatus() { return status; }
    public String getApprovedBy() { return approvedBy; }
    public String getApprovedLogin() { return approvedLogin; }
    public LocalDateTime getApprovedAt() { return approvedAt; }
    public String getApprovalHash() { return approvalHash; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public List<LoadRequestLine> getLines() { return lines; }
}

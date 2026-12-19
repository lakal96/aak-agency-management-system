package lk.aak.agency.today;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.time.LocalDate;
import java.time.LocalDateTime;

/** One reading the connector must do in Connect Plus (read only). NEW -> RUNNING -> DONE or FAILED. */
@Entity
@Table(name = "read_task")
public class ReadTask {

    public static final String MONTH_END = "MONTH_END", LORRY_STOCK = "LORRY_STOCK", PRESALES = "PRESALES";
    public static final String NEW = "NEW", RUNNING = "RUNNING", DONE = "DONE", FAILED = "FAILED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 20) private String kind;
    @Column(name = "for_date", nullable = false) private LocalDate forDate;
    @Column(nullable = false, length = 10) private String status = NEW;
    @Column(name = "requested_by", nullable = false, length = 100) private String requestedBy;
    @Column(name = "created_at", nullable = false) private LocalDateTime createdAt = BusinessTime.now();
    @Column(name = "started_at") private LocalDateTime startedAt;
    @Column(name = "finished_at") private LocalDateTime finishedAt;
    @Column(length = 500) private String note;

    protected ReadTask() { }

    ReadTask(String kind, LocalDate forDate, String requestedBy) {
        this.kind = kind; this.forDate = forDate; this.requestedBy = requestedBy;
    }

    void start() { status = RUNNING; startedAt = BusinessTime.now(); }
    void finish(String ok, String note) { status = ok; finishedAt = BusinessTime.now(); this.note = note == null ? null : note.substring(0, Math.min(500, note.length())); }

    public Long getId() { return id; }
    public String getKind() { return kind; }
    public LocalDate getForDate() { return forDate; }
    public String getStatus() { return status; }
    public String getRequestedBy() { return requestedBy; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
    public String getNote() { return note; }
}

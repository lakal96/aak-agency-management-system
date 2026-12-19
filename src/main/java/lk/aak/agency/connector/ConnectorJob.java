package lk.aak.agency.connector;

import jakarta.persistence.*;
import lk.aak.agency.util.BusinessTime;

import java.time.LocalDateTime;

/** One piece of work for the connector: fill the Connect Plus loading screen from an approved request and read it back (PREPARE), then save it (APPLY) only after a person asks. */
@Entity
@Table(name = "connector_job")
public class ConnectorJob {

    public static final String QUEUED = "QUEUED";
    public static final String PREPARING = "PREPARING";
    public static final String READY = "READY";
    public static final String BLOCKED = "BLOCKED";
    public static final String APPLY_REQUESTED = "APPLY_REQUESTED";
    public static final String APPLYING = "APPLYING";
    public static final String SAVED = "SAVED";
    public static final String FAILED = "FAILED";
    public static final String CANCELLED = "CANCELLED";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "load_request_id", nullable = false)
    private LoadRequest request;

    @Column(name = "job_type", nullable = false, length = 20)
    private String jobType = "LOADING";

    @Column(nullable = false, length = 16)
    private String status = QUEUED;

    @Column(name = "approval_hash", nullable = false, length = 64)
    private String approvalHash;

    @Column(name = "plan_json", columnDefinition = "LONGTEXT")
    private String planJson;

    @Column(length = 64)
    private String fingerprint;

    @Column(length = 1000)
    private String error;

    @Column(nullable = false)
    private boolean unsure;

    @Column(name = "steps_json", columnDefinition = "LONGTEXT")
    private String stepsJson;

    @Column(name = "created_by", nullable = false, length = 100)
    private String createdBy;

    @Column(name = "applied_by", length = 100)
    private String appliedBy;

    @Column(name = "applied_login", length = 100)
    private String appliedLogin;

    @Column(name = "override_note", length = 200)
    private String overrideNote;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = BusinessTime.now();

    @Column(name = "claimed_at")
    private LocalDateTime claimedAt;

    @Column(name = "prepared_at")
    private LocalDateTime preparedAt;

    @Column(name = "apply_requested_at")
    private LocalDateTime applyRequestedAt;

    @Column(name = "finished_at")
    private LocalDateTime finishedAt;

    protected ConnectorJob() { }

    ConnectorJob(LoadRequest request, String approvalHash, String createdBy) {
        this.request = request;
        this.approvalHash = approvalHash;
        this.createdBy = createdBy;
    }

    public boolean isOpen() {
        return QUEUED.equals(status) || PREPARING.equals(status) || READY.equals(status) || APPLY_REQUESTED.equals(status) || APPLYING.equals(status);
    }

    void setStatus(String status) { this.status = status; }
    void claim() { this.claimedAt = BusinessTime.now(); }
    void setPlan(String planJson, String fingerprint) { this.planJson = planJson; this.fingerprint = fingerprint; this.preparedAt = BusinessTime.now(); }
    void setSteps(String stepsJson) { this.stepsJson = stepsJson; }
    void fail(String error, boolean unsure) { this.status = FAILED; this.error = error == null ? null : error.substring(0, Math.min(1000, error.length())); this.unsure = unsure; this.finishedAt = BusinessTime.now(); }
    void finish(String status) { this.status = status; this.finishedAt = BusinessTime.now(); }
    void requestApply(String name, String login, String overrideNote) { this.status = APPLY_REQUESTED; this.appliedBy = name; this.appliedLogin = login; this.overrideNote = overrideNote; this.applyRequestedAt = BusinessTime.now(); }

    public Long getId() { return id; }
    public LoadRequest getRequest() { return request; }
    public String getStatus() { return status; }
    public String getApprovalHash() { return approvalHash; }
    public String getPlanJson() { return planJson; }
    public String getFingerprint() { return fingerprint; }
    public String getError() { return error; }
    public boolean isUnsure() { return unsure; }
    public String getStepsJson() { return stepsJson; }
    public String getCreatedBy() { return createdBy; }
    public String getAppliedBy() { return appliedBy; }
    public String getAppliedLogin() { return appliedLogin; }
    public String getOverrideNote() { return overrideNote; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public LocalDateTime getClaimedAt() { return claimedAt; }
    public LocalDateTime getPreparedAt() { return preparedAt; }
    public LocalDateTime getApplyRequestedAt() { return applyRequestedAt; }
    public LocalDateTime getFinishedAt() { return finishedAt; }
}

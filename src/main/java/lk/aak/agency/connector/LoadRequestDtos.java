package lk.aak.agency.connector;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/** What goes over the API. Plain records: the page and the connector both read these. */
public final class LoadRequestDtos {

    private LoadRequestDtos() { }

    public record LineIn(String productName, Integer asked, Integer onLorry, Double price) { }

    public record CreateRequest(String vehicle, LocalDate forDate, String requestedBy, List<LineIn> lines) { }

    public record ApprovedLine(Long id, Integer approved) { }

    public record ApprovedLines(List<ApprovedLine> lines) { }

    public record ApplyRequest(Long jobId) { }

    /** A line that was lowered to what Main Stores has: asked is what was approved before, now is what it is now, notLoaded is the difference. */
    public record FitLine(String productName, int was, int now, int notLoaded) { }

    public record FitOut(RequestOut request, List<FitLine> lowered) { }

    public record ReservationRequest(LocalDate forDate) { }

    public record UnloadRequest(String vehicle, LocalDate forDate, Integer counted) { }

    public record CountIn(Integer counted) { }

    public record RdSalesRequest(String vehicle, LocalDate forDate) { }

    public record DayEndRequest(String territory, LocalDate forDate) { }

    public record LineOut(Long id, int lineNo, String productName, int asked, Integer onLorry, int approved, Double price) { }

    public record Step(String at, String msg) { }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    public record Plan(List<List<Object>> lines, long packs, double amount, List<String> issues, List<String> warnings) { }

    public record JobOut(Long id, String status, Plan plan, String error, boolean unsure, List<Step> steps, String createdBy, String appliedBy,
                         String override, LocalDateTime preparedAt, LocalDateTime finishedAt, boolean canApplyBy) { }

    public record RequestOut(Long id, String vehicle, LocalDate forDate, String requestedBy, String source, String sourceRef, String status, String kind,
                             String approvedBy, LocalDateTime approvedAt, LocalDateTime createdAt, List<LineOut> lines, long packs, Double value, boolean valueComplete, JobOut job, Integer counted) { }

    public record ConnectorStatus(LocalDateTime lastSeen, boolean online, Boolean signedIn, String note) { }

    // ---- connector side
    public record ImportRequest(String vehicle, LocalDate forDate, String requestedBy, String sourceRef, String source, List<LineIn> lines) { }

    public record ImportResult(Long id, String outcome) { }

    public record WorkLine(String productName, int quantity) { }

    public record Work(Long jobId, String action, Long requestId, String vehicle, LocalDate forDate, String approvalHash, List<WorkLine> lines, String fingerprint, String source, String kind, Integer counted) { }

    public record Progress(String message) { }

    public record Prepared(boolean ok, List<String> issues, List<String> warnings, Map<String, Object> plan, String fingerprint) { }

    public record Applied(boolean ok, boolean verified, String error, boolean unsure, Map<String, Object> result) { }

    public record Beat(Boolean signedIn, String note) { }
}

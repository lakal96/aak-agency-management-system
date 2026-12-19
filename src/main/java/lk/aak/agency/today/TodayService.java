package lk.aak.agency.today;

import lk.aak.agency.connector.LoadRequest;
import lk.aak.agency.connector.LoadRequestRepository;
import lk.aak.agency.service.AuditLogService;
import lk.aak.agency.stocksnap.DayFlags;
import lk.aak.agency.stocksnap.DayFlagsRepository;
import lk.aak.agency.stocksnap.StockSnapService;
import lk.aak.agency.stocksnap.StockSnapshot;
import lk.aak.agency.stocksnap.StockSnapshotRepository;
import lk.aak.agency.today.TodayDtos.*;
import lk.aak.agency.util.BusinessTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * The Today page: one view of what Connect Plus says is done (Month End), what is on each lorry, what our own requests are doing, and what does not agree.
 * Refresh only queues READ-ONLY jobs for the connector. Nothing here writes to Connect Plus.
 */
@Service
@Transactional
public class TodayService {

    static final Map<String, String> SHORT = new LinkedHashMap<>();
    static {
        SHORT.put("MAKOLARTM-AV4", "AV4"); SHORT.put("MAKOLARTM-A", "A"); SHORT.put("MAKOLARTM-AV3", "AV3"); SHORT.put("MAKOLARTM-AV2", "AV2"); SHORT.put("SMMTMAKOLA-A", "SM-A");
    }
    static final String VAN = "MAKOLARTM-AV4";
    static final Duration STALE = Duration.ofHours(6), TASK_STUCK = Duration.ofMinutes(20), TASK_UNTAKEN = Duration.ofMinutes(30), FAILED_SHOWN = Duration.ofHours(1);

    private final ReadTaskRepository tasks;
    private final DayFlagsRepository flags;
    private final LoadRequestRepository requests;
    private final StockSnapshotRepository snaps;
    private final AuditLogService audit;

    public TodayService(ReadTaskRepository tasks, DayFlagsRepository flags, LoadRequestRepository requests, StockSnapshotRepository snaps, AuditLogService audit) {
        this.tasks = tasks; this.flags = flags; this.requests = requests; this.snaps = snaps; this.audit = audit;
    }

    // ------------------------------------------------------------------ the page

    public TodayOut refresh(LocalDate day, String by) {
        LocalDate d = checkDay(day);
        expireOld();
        for (String kind : List.of(ReadTask.MONTH_END, ReadTask.LORRY_STOCK, ReadTask.PRESALES)) {
            if (tasks.findFirstByKindAndForDateAndStatusInOrderByIdDesc(kind, d, List.of(ReadTask.NEW, ReadTask.RUNNING)).isPresent()) continue;
            ReadTask t = tasks.save(new ReadTask(kind, d, by));
            audit.recordAs(by, "READ_TASK_QUEUED", "ReadTask", t.getId(), kind + " " + d);
        }
        return board(d);
    }

    public TodayOut board(LocalDate day) {
        LocalDate d = checkDay(day), p = d.minusDays(1);
        expireOld();
        LocalDateTime now = BusinessTime.now();
        Map<String, DayFlags> today = byVehicle(d), prev = byVehicle(p);
        List<LoadRequest> reqs = requests.findByForDateBetweenOrderByForDateDescIdDesc(d, d);
        List<LorryOut> lorries = new ArrayList<>();
        List<WarningOut> warn = new ArrayList<>();

        LocalDateTime meRead = today.values().stream().map(DayFlags::getReadAt).max(Comparator.naturalOrder()).orElse(null);
        if (today.isEmpty()) warn.add(new WarningOut("warn", null, "NO_MONTH_END", "Month End has not been read for " + d + " yet. Press Refresh."));
        else if (Duration.between(meRead, now).compareTo(STALE) > 0) warn.add(new WarningOut("warn", null, "STALE_MONTH_END", "Month End was last read " + Duration.between(meRead, now).toHours() + " hours ago. Press Refresh."));

        // the day before must be closed before this day's end of day can be done
        if (prev.isEmpty()) warn.add(new WarningOut("info", null, "NO_PREVIOUS", "Month End has not been read for " + p + ", so I cannot tell whether it is closed."));
        else {
            List<String> open = new ArrayList<>();
            for (var e : SHORT.entrySet()) {
                DayFlags f = prev.get(e.getKey());
                if (f == null) continue;
                List<String> miss = new ArrayList<>();
                if (!f.isUnloading()) miss.add("unloading"); if (!f.isRdSales()) miss.add("RD sales"); if (!f.isDayEnd()) miss.add("Day End");
                if (!miss.isEmpty()) open.add(e.getValue() + ": " + String.join(", ", miss));
            }
            if (!open.isEmpty()) warn.add(new WarningOut("warn", null, "PREVIOUS_OPEN", p + " is not closed yet (" + String.join("; ", open) + "). Day End for " + d + " is refused until the RD sales of " + p + " are confirmed."));
        }

        for (var e : SHORT.entrySet()) {
            String v = e.getKey();
            LoadRequest load = reqs.stream().filter((r) -> r.getVehicleCode().equals(v) && r.isLoad() && !LoadRequest.CANCELLED.equals(r.getStatus())).findFirst().orElse(null);
            // the reading OF THIS DAY first: looking at another day and reading its stock must not hide this day's stock
            StockSnapshot open = snaps.findFirstByScopeAndStatusAndAsOfDateOrderByIdDesc(v, StockSnapshot.OK, d).orElseGet(() -> snaps.findFirstByScopeAndStatusOrderByIdDesc(v, StockSnapshot.OK).orElse(null));
            boolean openForDay = open != null && d.equals(open.getAsOfDate());
            long packs = load == null ? 0 : load.getLines().stream().mapToLong((l) -> l.getApproved() > 0 ? l.getApproved() : l.getAsked()).sum();
            lorries.add(new LorryOut(v, e.getValue(), VAN.equals(v), flagsOf(today.get(v)), flagsOf(prev.get(v)), openForDay ? open.getTotalPacks() : null, open == null ? null : open.getTakenAt(), openForDay,
                    load == null ? null : load.getId(), load == null ? null : load.getStatus(), load == null ? null : packs, load == null ? null : load.getSource()));

            DayFlags f = today.get(v);
            boolean notSaved = load != null && !LoadRequest.SAVED.equals(load.getStatus());
            if (notSaved && f != null && f.isLoading())
                warn.add(new WarningOut("warn", v, "ALREADY_LOADED", "Connect Plus already shows loading done for " + e.getValue() + " on " + d + ". Do not load again until you have looked at the lorry's stock."));
            if (notSaved && openForDay && !VAN.equals(v) && open.getTotalPacks() >= packs && packs > 0)
                warn.add(new WarningOut("warn", v, "STOCK_COVERS_LIST", e.getValue() + " already holds " + open.getTotalPacks() + " packs on " + d + ", which covers the list of " + packs + " packs. It may already be loaded."));
            if (f != null && f.isUnloading() && d.equals(BusinessTime.today()) && now.getHour() < 15)
                warn.add(new WarningOut("info", v, "UNLOADING_EARLY", "Month End shows unloading done for " + e.getValue() + " on " + d + " already, which is early in the day. Month End flags can be wrong; check the lorry."));
        }

        boolean reservationAsked = reqs.stream().anyMatch((r) -> r.isReservation() && !LoadRequest.CANCELLED.equals(r.getStatus()) && !LoadRequest.SAVED.equals(r.getStatus()));
        long resDone = SHORT.keySet().stream().filter((v) -> !VAN.equals(v) && today.get(v) != null && today.get(v).isReservation()).count();
        if (reservationAsked && resDone == 4) warn.add(new WarningOut("warn", null, "ALREADY_RESERVED", "Connect Plus already shows the reservation done for " + d + ". Cancel our reservation request unless you know it is needed."));

        List<ReadTask> forDay = tasks.findByForDateOrderByIdDesc(d);
        LocalDateTime presales = forDay.stream().filter((t) -> ReadTask.PRESALES.equals(t.getKind()) && ReadTask.DONE.equals(t.getStatus())).map(ReadTask::getFinishedAt).max(Comparator.naturalOrder()).orElse(null);
        if (presales == null) warn.add(new WarningOut("info", null, "NO_PRESALES", "The pre-sales lists for " + d + " have not been read yet."));
        for (ReadTask t : forDay) if (ReadTask.FAILED.equals(t.getStatus()) && t.getFinishedAt() != null && Duration.between(t.getFinishedAt(), now).compareTo(FAILED_SHOWN) < 0)
            warn.add(new WarningOut("warn", null, "READ_FAILED", "A reading failed (" + label(t.getKind()) + "): " + (t.getNote() == null ? "no reason given" : t.getNote())));

        List<TaskOut> taskOut = forDay.stream().limit(9).map((t) -> new TaskOut(t.getId(), t.getKind(), t.getStatus(), t.getRequestedBy(), t.getCreatedAt(), t.getFinishedAt(), t.getNote())).toList();
        boolean refreshing = forDay.stream().anyMatch((t) -> ReadTask.NEW.equals(t.getStatus()) || ReadTask.RUNNING.equals(t.getStatus()));
        return new TodayOut(d, p, lorries, taskOut, warn, meRead, presales, refreshing);
    }

    // ------------------------------------------------------------------ the connector

    /** the connector asks for its next reading; at most one is RUNNING at a time */
    public ReadWork next() {
        expireOld();
        if (!tasks.findByStatusIn(List.of(ReadTask.RUNNING)).isEmpty()) return null;
        ReadTask t = tasks.findFirstByStatusOrderByIdAsc(ReadTask.NEW).orElse(null);
        if (t == null) return null;
        t.start();
        return new ReadWork(t.getId(), t.getKind(), t.getForDate());
    }

    public void finish(Long id, boolean ok, String note) {
        ReadTask t = tasks.findById(id).orElseThrow(() -> new IllegalArgumentException("Unknown reading."));
        if (!ReadTask.RUNNING.equals(t.getStatus())) throw new IllegalArgumentException("This reading is not running.");
        t.finish(ok ? ReadTask.DONE : ReadTask.FAILED, note);
        audit.recordAs("connector", ok ? "READ_TASK_DONE" : "READ_TASK_FAILED", "ReadTask", t.getId(), t.getKind() + " " + t.getForDate() + (note == null ? "" : ": " + note));
    }

    // ------------------------------------------------------------------ helpers

    private void expireOld() {
        LocalDateTime now = BusinessTime.now();
        for (ReadTask t : tasks.findByStatusIn(List.of(ReadTask.NEW, ReadTask.RUNNING))) {
            if (ReadTask.NEW.equals(t.getStatus()) && Duration.between(t.getCreatedAt(), now).compareTo(TASK_UNTAKEN) > 0) t.finish(ReadTask.FAILED, "Nobody picked this up. Is the connector running?");
            else if (ReadTask.RUNNING.equals(t.getStatus()) && t.getStartedAt() != null && Duration.between(t.getStartedAt(), now).compareTo(TASK_STUCK) > 0) t.finish(ReadTask.FAILED, "The reading took too long and was dropped.");
        }
    }

    private Map<String, DayFlags> byVehicle(LocalDate d) {
        Map<String, DayFlags> m = new HashMap<>();
        for (DayFlags f : flags.findByForDateBetweenOrderByForDateDescVehicleCodeAsc(d, d)) m.put(f.getVehicleCode(), f);
        return m;
    }

    private static Flags flagsOf(DayFlags f) {
        return f == null ? new Flags(false, false, false, false, false, false, null) : new Flags(true, f.isLoading(), f.isReservation(), f.isUnloading(), f.isRdSales(), f.isDayEnd(), f.getReadAt());
    }

    private static LocalDate checkDay(LocalDate day) {
        LocalDate today = BusinessTime.today();
        LocalDate d = day == null ? today : day;
        if (d.isBefore(today.minusDays(3)) || d.isAfter(today.plusDays(2))) throw new IllegalArgumentException("Only the last three days, today and the next two days can be shown.");
        return d;
    }

    private static String label(String kind) {
        return switch (kind) { case ReadTask.MONTH_END -> "Month End"; case ReadTask.LORRY_STOCK -> "lorry stock"; case ReadTask.PRESALES -> "pre-sales lists"; default -> kind; };
    }
}

package lk.aak.agency.connector;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import lk.aak.agency.connector.LoadRequestDtos.*;
import lk.aak.agency.creditbills.CreditBillService;
import lk.aak.agency.service.AuditLogService;
import lk.aak.agency.stocksnap.StockSnapService;
import lk.aak.agency.util.BusinessTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * Load requests and the connector's jobs. The rules that keep the money and the stock safe live here, in code, not in anyone's judgement:
 * only an approved request can be prepared; a prepared job is only good for 30 minutes; the person who approved cannot also press Apply
 * (the owner can, and it is flagged); a changed approval cancels the job; the connector can only do what a job says.
 * Nothing in this class writes to Connect Plus: the connector does that, after a person pressed Apply.
 */
@Service
@Transactional
public class LoadRequestService {

    static final Duration READY_GOOD_FOR = Duration.ofMinutes(30);
    static final Duration PREPARE_PATIENCE = Duration.ofMinutes(10);
    static final Duration APPLY_PATIENCE = Duration.ofMinutes(15);
    static final Duration ONLINE_WITHIN = Duration.ofMinutes(2);
    static final int MAX_LINES = 250;
    static final int MAX_QTY = 100_000;
    private static final DateTimeFormatter AT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final LoadRequestRepository requests;
    private final ConnectorJobRepository jobs;
    private final ConnectorHeartbeatRepository beats;
    private final AuditLogService audit;
    private final ObjectMapper json;
    private final CreditBillService creditBills;

    public LoadRequestService(LoadRequestRepository requests, ConnectorJobRepository jobs, ConnectorHeartbeatRepository beats, AuditLogService audit, ObjectMapper json, CreditBillService creditBills) {
        this.requests = requests;
        this.jobs = jobs;
        this.beats = beats;
        this.audit = audit;
        this.json = json;
        this.creditBills = creditBills;
    }

    // ------------------------------------------------------------------ people

    @Transactional(readOnly = true)
    public List<RequestOut> list(LocalDate from, LocalDate to, String login, boolean admin) {
        List<LoadRequest> found = requests.findByForDateBetweenOrderByForDateDescIdDesc(from, to);
        List<RequestOut> out = new ArrayList<>();
        for (LoadRequest r : found) out.add(view(r, login, admin));
        return out;
    }

    @Transactional
    public RequestOut get(Long id, String login, boolean admin) {
        LoadRequest r = find(id);
        expireStale(r);
        return view(r, login, admin);
    }

    public RequestOut create(CreateRequest in, String byName) {
        String vehicle = clean(in.vehicle(), 60, "Choose the lorry.");
        if (in.forDate() == null) throw new IllegalArgumentException("Choose the day this load is for.");
        LoadRequest r = new LoadRequest(vehicle, in.forDate(), clean(in.requestedBy(), 100, "Write who asked."), "manual", "");
        addLines(r, in.lines());
        replaceEarlierNew(r);
        requests.save(r);
        audit.record("LOAD_REQUEST_CREATE", "LoadRequest", r.getId(), vehicle + " " + in.forDate() + " by hand, " + r.getLines().size() + " lines");
        return view(r, "", false);
    }

    public RequestOut setApproved(Long id, ApprovedLines in, String login, boolean admin) {
        LoadRequest r = find(id);
        if (!LoadRequest.NEW.equals(r.getStatus())) throw new IllegalArgumentException("The quantities can only be changed before the load is approved. Re-open it first.");
        Map<Long, Integer> wanted = new HashMap<>();
        for (ApprovedLine l : in == null || in.lines() == null ? List.<ApprovedLine>of() : in.lines()) {
            if (l.id() == null || l.approved() == null || l.approved() < 0 || l.approved() > MAX_QTY) throw new IllegalArgumentException("Each approved quantity must be a number from 0 to " + MAX_QTY + ".");
            wanted.put(l.id(), l.approved());
        }
        for (LoadRequestLine line : r.getLines()) if (wanted.containsKey(line.getId())) line.setApproved(wanted.get(line.getId()));
        r.touch();
        audit.record("LOAD_REQUEST_QUANTITIES", "LoadRequest", r.getId(), "approved quantities changed, " + packs(r) + " packs");
        return view(r, login, admin);
    }

    private static final java.util.regex.Pattern SHORT = java.util.regex.Pattern.compile("^(.*): loads (\\d+) but Main Stores has only (\\d+)$");

    /**
     * "Fit to Main Stores stock": the last reading of this load said which lines ask for more than Main Stores has ("X: loads 11 but Main Stores
     * has only 3"). Those lines are lowered to what the store has (0 removes the line from the load). The approval is withdrawn if there was one, and what was
     * left out is returned and written to the audit log, so the shortage is never lost. Nothing is changed in Connect Plus; the list must be read and approved again.
     */
    public FitOut fitToStock(Long id, String login, boolean admin) {
        LoadRequest r = find(id);
        if (!r.isLoad()) throw new IllegalArgumentException("Only a load can be fitted to Main Stores stock.");
        if (LoadRequest.SAVED.equals(r.getStatus())) throw new IllegalArgumentException("This load was already saved in Connect Plus.");
        ConnectorJob last = jobs.findFirstByRequestIdOrderByIdDesc(r.getId()).orElse(null);
        if (last == null || last.getPlanJson() == null) throw new IllegalArgumentException("Read the items first: the shortage comes from Connect Plus's own answer.");
        List<String> issues = new ArrayList<>();
        try {
            Map<String, Object> plan = json.readValue(last.getPlanJson(), new tools.jackson.core.type.TypeReference<Map<String, Object>>() { });
            if (plan.get("issues") instanceof List<?> l) for (Object o : l) issues.add(String.valueOf(o));
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The last reading could not be understood. Read the items again.");
        }
        Map<String, Integer> store = new LinkedHashMap<>();
        for (String issue : issues) {
            java.util.regex.Matcher m = SHORT.matcher(issue.trim());
            if (m.matches()) store.put(m.group(1).trim(), Integer.parseInt(m.group(3)));
        }
        if (store.isEmpty()) throw new IllegalArgumentException("The last reading did not report a Main Stores shortage, so there is nothing to fit. Read the items again.");
        if (LoadRequest.APPROVED.equals(r.getStatus())) reopen(id, login, admin);
        List<FitLine> lowered = new ArrayList<>();
        for (LoadRequestLine line : r.getLines()) {
            Integer has = store.get(line.getProductName());
            if (has == null || line.getApproved() <= has) continue;
            lowered.add(new FitLine(line.getProductName(), line.getApproved(), has, line.getApproved() - has));
            line.setApproved(has);
        }
        r.touch();
        audit.record("LOAD_FIT_TO_STOCK", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate() + ": " + (lowered.isEmpty() ? "nothing to lower" : lowered.stream().map(l -> l.productName() + " " + l.was() + "→" + l.now()).collect(java.util.stream.Collectors.joining("; "))));
        return new FitOut(view(r, login, admin), lowered);
    }

    public RequestOut approve(Long id, String name, String login, boolean admin) {
        LoadRequest r = find(id);
        if (!LoadRequest.NEW.equals(r.getStatus())) throw new IllegalArgumentException("This load is not waiting for approval (it is " + r.getStatus().toLowerCase(Locale.ROOT) + ").");
        if (readsFirst(r)) {
            // RD sales and unloads are read first and approved afterwards: the approval is of the list that was READ from Connect Plus
            ConnectorJob seen = jobs.findFirstByRequestIdOrderByIdDesc(r.getId()).orElse(null);
            if (seen == null || !ConnectorJob.READY.equals(seen.getStatus())) throw new IllegalArgumentException("Read the items from Connect Plus first. Approve only what you have looked at.");
            expire(seen);
            if (!ConnectorJob.READY.equals(seen.getStatus())) throw new IllegalArgumentException("The reading is too old. Read it again, then approve.");
            if (!hashOf(r).equals(seen.getApprovalHash())) throw new IllegalArgumentException("The count changed after the reading. Read it again, then approve.");
            if (r.isUnload() && r.getCountedTotal() != null && !admin && r.getRequestedBy().equalsIgnoreCase(name)) throw new IllegalArgumentException("The person who counted cannot also approve the count. Ask another checker (the owner may).");
        } else if (!r.isReservation() && packs(r) <= 0) throw new IllegalArgumentException("Nothing to approve: every approved quantity is 0.");
        r.approve(name, login, hashOf(r));
        audit.record("LOAD_REQUEST_APPROVE", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate() + " " + packs(r) + " packs");
        return view(r, login, admin);
    }

    public RequestOut reopen(Long id, String login, boolean admin) {
        LoadRequest r = find(id);
        if (LoadRequest.SAVED.equals(r.getStatus())) throw new IllegalArgumentException("This load was already saved in Connect Plus. It cannot be re-opened.");
        if (!jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.APPLYING)).isEmpty()) throw new IllegalArgumentException("It is being saved in Connect Plus right now. Wait for it to finish.");
        cancelOpenJobs(r, "The approval was withdrawn");
        r.reopen();
        audit.record("LOAD_REQUEST_REOPEN", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate());
        return view(r, login, admin);
    }

    public RequestOut prepare(Long id, String name, String login, boolean admin) {
        LoadRequest r = find(id);
        if (readsFirst(r)) {
            // read first, approved afterwards: the reading is the thing a person approves
            if (!LoadRequest.NEW.equals(r.getStatus())) throw new IllegalArgumentException("This has been approved already. Open it again if it must be read again.");
        } else {
            if (!LoadRequest.APPROVED.equals(r.getStatus())) throw new IllegalArgumentException("Approve the load first.");
            if (!hashOf(r).equals(r.getApprovalHash())) throw new IllegalArgumentException("The approved quantities changed after approval. Re-open the load and approve it again.");
        }
        if (!jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.APPLYING, ConnectorJob.APPLY_REQUESTED)).isEmpty()) throw new IllegalArgumentException("It is being saved right now.");
        cancelOpenJobs(r, "Replaced by a newer preparation");
        ConnectorJob job = new ConnectorJob(r, readsFirst(r) ? hashOf(r) : r.getApprovalHash(), name);
        addStep(job, "Prepare asked by " + name + ". Nothing will be saved in Connect Plus.");
        jobs.save(job);
        audit.record("LOAD_PREPARE", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate());
        return view(r, login, admin);
    }

    public RequestOut apply(Long id, ApplyRequest in, String name, String login, boolean admin) {
        LoadRequest r = find(id);
        ConnectorJob job = in == null || in.jobId() == null ? null : jobs.findById(in.jobId()).orElse(null);
        if (job == null || !job.getRequest().getId().equals(r.getId())) throw new NoSuchElementException("That preparation was not found.");
        expireStale(r);
        if (!ConnectorJob.READY.equals(job.getStatus())) throw new IllegalArgumentException("This preparation is not ready to save (it is " + job.getStatus().toLowerCase(Locale.ROOT) + ").");
        if (!LoadRequest.APPROVED.equals(r.getStatus()) || !job.getApprovalHash().equals(r.getApprovalHash()) || !hashOf(r).equals(r.getApprovalHash())) {
            job.fail("The approval changed after this was prepared. Nothing was saved.", false);
            throw new IllegalArgumentException("The approval changed after this was prepared. Prepare it again.");
        }
        String override = null;
        if (login != null && login.equalsIgnoreCase(r.getApprovedLogin())) {
            if (!admin) throw new IllegalArgumentException("The person who approved this load cannot also save it. Ask another checker (the owner may).");
            override = "The owner saved a load the owner approved";
        }
        job.requestApply(name, login, override);
        addStep(job, "Save asked by " + name + (override == null ? "" : " (" + override + ")"));
        audit.record("LOAD_APPLY_REQUEST", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate() + (override == null ? "" : " OVERRIDE"));
        return view(r, login, admin);
    }

    public RequestOut cancelJob(Long id, String login, boolean admin) {
        LoadRequest r = find(id);
        if (!jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.APPLYING)).isEmpty()) throw new IllegalArgumentException("It is being saved in Connect Plus right now.");
        cancelOpenJobs(r, "Cancelled by a person");
        audit.record("LOAD_JOB_CANCEL", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate());
        return view(r, login, admin);
    }

    /** Starts the daily stock reservation for a day. One per day: a cancelled one does not count. */
    public RequestOut createReservation(ReservationRequest in, String name, String login, boolean admin) {
        if (in == null || in.forDate() == null) throw new IllegalArgumentException("The day is missing.");
        LocalDate today = BusinessTime.today();
        if (in.forDate().isBefore(today.minusDays(1)) || in.forDate().isAfter(today.plusDays(2))) throw new IllegalArgumentException("Only today, tomorrow and the day after are accepted.");
        for (LoadRequest ex : requests.findByForDateBetweenOrderByForDateDescIdDesc(in.forDate(), in.forDate()))
            if (ex.isReservation() && !LoadRequest.CANCELLED.equals(ex.getStatus())) throw new IllegalArgumentException("A stock reservation for this day already exists.");
        LoadRequest r = new LoadRequest(LoadRequest.RESERVATION_VEHICLE, in.forDate(), clean(name, 100, "Who is asking?"), LoadRequest.RESERVATION_SOURCE, "");
        requests.save(r);
        audit.record("RESERVATION_CREATE", "LoadRequest", r.getId(), "stock reservation " + in.forDate());
        return view(r, login, admin);
    }

    /** Starts the evening unload of one lorry: the person who counted the lorry gives the packs. One per lorry and day (a cancelled one does not count). */
    public RequestOut createUnload(UnloadRequest in, String name, String login, boolean admin) {
        if (in == null || in.forDate() == null) throw new IllegalArgumentException("The day is missing.");
        String vehicle = clean(in.vehicle(), 60, "The lorry is missing.");
        if (!StockSnapService.LORRIES.contains(vehicle)) throw new IllegalArgumentException("Unknown lorry.");
        LocalDate today = BusinessTime.today();
        if (in.forDate().isBefore(today.minusDays(2)) || in.forDate().isAfter(today)) throw new IllegalArgumentException("An unload can be started for today or the last two days.");
        Integer counted = in.counted() == null ? null : checkCount(in.counted());
        for (LoadRequest ex : requests.findByForDateBetweenOrderByForDateDescIdDesc(in.forDate(), in.forDate()))
            if (ex.isUnload() && ex.getVehicleCode().equals(vehicle) && !LoadRequest.CANCELLED.equals(ex.getStatus())) throw new IllegalArgumentException("An unload for this lorry and day already exists (it is " + ex.getStatus().toLowerCase(Locale.ROOT) + ").");
        LoadRequest r = new LoadRequest(vehicle, in.forDate(), clean(name, 100, "Who counted?"), LoadRequest.UNLOAD_SOURCE, "");
        r.setCountedTotal(counted);
        requests.save(r);
        audit.record("UNLOAD_CREATE", "LoadRequest", r.getId(), vehicle + " " + in.forDate() + (counted == null ? " no count" : " counted " + counted));
        return view(r, login, admin);
    }

    /** Starts the evening RD sales of one lorry. Nothing is typed: the connector reads the bills, a person approves what was read, another person saves. */
    public RequestOut createRdSales(RdSalesRequest in, String name, String login, boolean admin) {
        if (in == null || in.forDate() == null) throw new IllegalArgumentException("The day is missing.");
        String vehicle = clean(in.vehicle(), 60, "The lorry is missing.");
        if (!StockSnapService.LORRIES.contains(vehicle)) throw new IllegalArgumentException("Unknown lorry.");
        LocalDate today = BusinessTime.today();
        if (in.forDate().isBefore(today.minusDays(4)) || in.forDate().isAfter(today)) throw new IllegalArgumentException("RD sales can be started for today or the last four days.");
        for (LoadRequest ex : requests.findByForDateBetweenOrderByForDateDescIdDesc(in.forDate(), in.forDate()))
            if (ex.isRdSales() && ex.getVehicleCode().equals(vehicle) && !LoadRequest.CANCELLED.equals(ex.getStatus())) throw new IllegalArgumentException("RD sales for this lorry and day already exist (they are " + ex.getStatus().toLowerCase(Locale.ROOT) + ").");
        LoadRequest r = new LoadRequest(vehicle, in.forDate(), clean(name, 100, "Who is asking?"), LoadRequest.RD_SALES_SOURCE, "");
        requests.save(r);
        audit.record("RDSALES_CREATE", "LoadRequest", r.getId(), vehicle + " " + in.forDate());
        return view(r, login, admin);
    }

    /** The two territories of Connect Plus (Day End is done per territory, not per lorry). */
    static final List<String> TERRITORIES = List.of("MAKOLARTM-A", "SMMTMAKOLA-A");

    /** Starts the Day End of one territory and day: the connector reads the lorries' work status, a person approves what was read, another person saves. */
    public RequestOut createDayEnd(DayEndRequest in, String name, String login, boolean admin) {
        if (in == null || in.forDate() == null) throw new IllegalArgumentException("The day is missing.");
        String territory = clean(in.territory(), 60, "The territory is missing.");
        if (!TERRITORIES.contains(territory)) throw new IllegalArgumentException("Unknown territory.");
        LocalDate today = BusinessTime.today();
        if (in.forDate().isBefore(today.minusDays(4)) || in.forDate().isAfter(today)) throw new IllegalArgumentException("Day End can be started for today or the last four days.");
        for (LoadRequest ex : requests.findByForDateBetweenOrderByForDateDescIdDesc(in.forDate(), in.forDate()))
            if (ex.isDayEnd() && ex.getVehicleCode().equals(territory) && !LoadRequest.CANCELLED.equals(ex.getStatus())) throw new IllegalArgumentException("Day End for this territory and day already exists (it is " + ex.getStatus().toLowerCase(Locale.ROOT) + ").");
        LoadRequest r = new LoadRequest(territory, in.forDate(), clean(name, 100, "Who is asking?"), LoadRequest.DAY_END_SOURCE, "");
        requests.save(r);
        audit.record("DAYEND_CREATE", "LoadRequest", r.getId(), territory + " " + in.forDate());
        return view(r, login, admin);
    }

    /** The count can only change while nobody has approved it; changing it later needs a re-open, so an approved count can never move. */
    public RequestOut setCount(Long id, CountIn in, String login, boolean admin) {
        LoadRequest r = find(id);
        if (!r.isUnload()) throw new IllegalArgumentException("Only an unload has a count.");
        if (!LoadRequest.NEW.equals(r.getStatus())) throw new IllegalArgumentException("The count can only be changed before it is approved. Re-open it first.");
        r.setCountedTotal(in == null || in.counted() == null ? null : checkCount(in.counted()));
        cancelOpenJobs(r, "The count changed: the reading is withdrawn");
        audit.record("UNLOAD_COUNT", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate() + (r.getCountedTotal() == null ? " count removed" : " counted " + r.getCountedTotal()));
        return view(r, login, admin);
    }

    private static int checkCount(Integer n) {
        if (n == null || n < 0 || n > 1_000_000) throw new IllegalArgumentException("Type the packs counted on the lorry (a number from 0 to 1,000,000).");
        return n;
    }

    /** Cancels a request nobody has saved. A busy job (reading or saving right now) must finish or be stopped first. */
    public RequestOut cancelRequest(Long id, String login, boolean admin) {
        LoadRequest r = find(id);
        if (!LoadRequest.NEW.equals(r.getStatus()) && !LoadRequest.APPROVED.equals(r.getStatus())) throw new IllegalArgumentException("Only a request that is not saved yet can be cancelled (this one is " + r.getStatus().toLowerCase(Locale.ROOT) + ").");
        if (!jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.PREPARING, ConnectorJob.APPLY_REQUESTED, ConnectorJob.APPLYING)).isEmpty()) throw new IllegalArgumentException("The connector is working on it right now. Stop that first, or wait for it to finish.");
        cancelOpenJobs(r, "The request was cancelled");
        r.cancel();
        audit.record("LOAD_REQUEST_CANCEL", "LoadRequest", r.getId(), r.getVehicleCode() + " " + r.getForDate());
        return view(r, login, admin);
    }

    @Transactional(readOnly = true)
    public ConnectorStatus connectorStatus() {
        ConnectorHeartbeat b = beats.findById(1L).orElse(null);
        if (b == null || b.getLastSeen() == null) return new ConnectorStatus(null, false, null, null);
        boolean online = Duration.between(b.getLastSeen(), BusinessTime.now()).compareTo(ONLINE_WITHIN) <= 0;
        return new ConnectorStatus(b.getLastSeen(), online, online ? b.getSignedIn() : null, b.getNote());
    }

    // ------------------------------------------------------------------ connector

    public ImportResult importFromInbox(ImportRequest in) {
        String vehicle = clean(in.vehicle(), 60, "The lorry is missing.");
        if (in.forDate() == null) throw new IllegalArgumentException("The day is missing.");
        LocalDate today = BusinessTime.today();
        if (in.forDate().isBefore(today.minusDays(1)) || in.forDate().isAfter(today.plusDays(2))) throw new IllegalArgumentException("Only today, tomorrow and the day after are accepted.");
        String ref = in.sourceRef() == null ? "" : in.sourceRef().trim();
        String source = in.source() == null || in.source().isBlank() ? "inbox" : in.source().trim();
        if (!source.equals("inbox") && !source.equals("presales")) throw new IllegalArgumentException("Unknown request source.");
        List<LoadRequest> sameDay = requests.findByForDateBetweenOrderByForDateDescIdDesc(in.forDate(), in.forDate());
        for (LoadRequest ex : sameDay) {
            if (!ex.getVehicleCode().equals(vehicle) || !ex.isLoad() || LoadRequest.CANCELLED.equals(ex.getStatus())) continue;
            if (ex.getSource().equals(source) && ex.getSourceRef().equals(ref)) { fillMissingPrices(ex, in.lines()); return new ImportResult(ex.getId(), "unchanged"); }
            if (!LoadRequest.NEW.equals(ex.getStatus())) return new ImportResult(ex.getId(), "ignored: the earlier request is already " + ex.getStatus().toLowerCase(Locale.ROOT));
        }
        LoadRequest r = new LoadRequest(vehicle, in.forDate(), clean(in.requestedBy(), 100, "The name is missing."), source, ref);
        addLines(r, in.lines());
        replaceEarlierNew(r);
        requests.save(r);
        audit.recordAs("connector", "LOAD_REQUEST_IMPORT", "LoadRequest", r.getId(), vehicle + " " + in.forDate() + " " + source + " " + ref + ", " + r.getLines().size() + " lines");
        return new ImportResult(r.getId(), "created");
    }

    /** The connector asks for work. One piece of work at a time: nothing is handed out while another is being worked on. Saving has priority. */
    public Optional<Work> next(Boolean signedIn, String note) {
        beat(signedIn, note);
        expireStaleAll();
        if (jobs.existsByStatusIn(List.of(ConnectorJob.PREPARING, ConnectorJob.APPLYING))) return Optional.empty();
        List<ConnectorJob> waiting = jobs.findByStatusInOrderByIdAsc(List.of(ConnectorJob.APPLY_REQUESTED, ConnectorJob.QUEUED));
        ConnectorJob job = waiting.stream().filter(j -> ConnectorJob.APPLY_REQUESTED.equals(j.getStatus())).findFirst().or(() -> waiting.stream().findFirst()).orElse(null);
        if (job == null) return Optional.empty();
        LoadRequest r = job.getRequest();
        boolean apply = ConnectorJob.APPLY_REQUESTED.equals(job.getStatus());
        boolean readOnlyFirst = readsFirst(r) && !apply && LoadRequest.NEW.equals(r.getStatus());
        if ((!LoadRequest.APPROVED.equals(r.getStatus()) && !readOnlyFirst) || !hashOf(r).equals(job.getApprovalHash())) {
            job.fail("The approval changed before the connector took this. Nothing was saved.", false);
            return Optional.empty();
        }
        job.setStatus(apply ? ConnectorJob.APPLYING : ConnectorJob.PREPARING);
        job.claim();
        addStep(job, apply ? "The connector started saving in Connect Plus" : "The connector started filling the Connect Plus screen");
        List<WorkLine> lines = new ArrayList<>();
        for (LoadRequestLine l : r.getLines()) if (l.getApproved() > 0) lines.add(new WorkLine(l.getProductName(), l.getApproved()));
        return Optional.of(new Work(job.getId(), apply ? "APPLY" : "PREPARE", r.getId(), r.getVehicleCode(), r.getForDate(), job.getApprovalHash(), lines, apply ? job.getFingerprint() : null, "presales".equals(r.getSource()) ? "presales" : "approved", kindOf(r), r.getCountedTotal()));
    }

    public void progress(Long jobId, Progress in) {
        ConnectorJob job = job(jobId);
        if (in != null && in.message() != null) addStep(job, in.message());
    }

    public void prepared(Long jobId, Prepared in) {
        ConnectorJob job = job(jobId);
        if (!ConnectorJob.PREPARING.equals(job.getStatus())) throw new IllegalArgumentException("This job is not being prepared.");
        Map<String, Object> plan = new LinkedHashMap<>(in.plan() == null ? Map.of() : in.plan());
        plan.put("issues", in.issues() == null ? List.of() : in.issues());
        plan.put("warnings", in.warnings() == null ? List.of() : in.warnings());
        try { job.setPlan(json.writeValueAsString(plan), in.fingerprint()); } catch (JacksonException e) { throw new IllegalArgumentException("The plan could not be stored."); }
        job.setStatus(in.ok() ? ConnectorJob.READY : ConnectorJob.BLOCKED);
        addStep(job, in.ok() ? (job.getRequest().isRdSales() ? "Ready: the bills were read. Look at them, approve, then a different person presses Save." : job.getRequest().isDayEnd() ? "Ready: the lorries were read. Look at them, approve, then a different person presses Save." : job.getRequest().isUnload() ? "Ready: the items were read. Check them, approve, then a different person presses Save." : "Ready: the screen matches the approved list. A different person can now press Save.") : "Blocked: the screen differs from the approved list.");
        audit.recordAs("connector", "LOAD_PREPARED", "LoadRequest", job.getRequest().getId(), job.getStatus());
    }

    public void applied(Long jobId, Applied in) {
        ConnectorJob job = job(jobId);
        if (!ConnectorJob.APPLYING.equals(job.getStatus())) throw new IllegalArgumentException("This job is not being saved.");
        if (in.ok()) {
            job.finish(ConnectorJob.SAVED);
            job.getRequest().markSaved();
            if (job.getRequest().isRdSales()) creditBills.capture(job.getRequest(), job.getPlanJson());   // every bill confirmed as credit goes on the follow-up list
            addStep(job, in.verified() ? "Saved in Connect Plus and the check afterwards matched." : "Connect Plus said saved, but the check afterwards did not match. Look at Connect Plus.");
        } else {
            job.fail(in.error() == null ? "The save failed." : in.error(), in.unsure());
            addStep(job, "Failed: " + job.getError());
        }
        audit.recordAs("connector", "LOAD_APPLIED", "LoadRequest", job.getRequest().getId(), job.getStatus() + (in.verified() ? " verified" : "") + (in.unsure() ? " UNSURE" : ""));
    }

    public void beat(Boolean signedIn, String note) {
        ConnectorHeartbeat b = beats.findById(1L).orElseGet(() -> beats.save(new ConnectorHeartbeat()));
        b.beat(signedIn, note, BusinessTime.now());
    }

    // ------------------------------------------------------------------ helpers

    /** RD sales, unloads and Day End are READ from Connect Plus first (nothing is saved); a person approves what was read; another person saves. */
    private static boolean readsFirst(LoadRequest r) { return r.isRdSales() || r.isUnload() || r.isDayEnd(); }

    private LoadRequest find(Long id) {
        return requests.findById(id).orElseThrow(() -> new NoSuchElementException("That load request was not found."));
    }

    private ConnectorJob job(Long id) {
        return jobs.findById(id).orElseThrow(() -> new NoSuchElementException("That job was not found."));
    }

    private static String clean(String s, int max, String message) {
        String t = s == null ? "" : s.trim().replaceAll("\\s+", " ");
        if (t.isEmpty()) throw new IllegalArgumentException(message);
        return t.substring(0, Math.min(max, t.length()));
    }

    /** The same request handed in again may bring prices that were not known the first time. Quantities and approvals are never touched. */
    private static void fillMissingPrices(LoadRequest ex, List<LineIn> incoming) {
        if (incoming == null) return;
        Map<String, Double> byName = new HashMap<>();
        for (LineIn l : incoming) if (l != null && l.productName() != null && l.price() != null && l.price() > 0 && l.price() < 1_000_000) byName.put(l.productName().trim(), l.price());
        for (LoadRequestLine l : ex.getLines()) {
            Double p = byName.get(l.getProductName());
            if (l.getPrice() == null && p != null) l.setPrice(java.math.BigDecimal.valueOf(p).setScale(2, java.math.RoundingMode.HALF_UP));
        }
    }

    private static void addLines(LoadRequest r, List<LineIn> lines) {
        if (lines == null || lines.isEmpty()) throw new IllegalArgumentException("Add at least one product.");
        if (lines.size() > MAX_LINES) throw new IllegalArgumentException("Too many products on one request (" + MAX_LINES + " at most).");
        for (LineIn l : lines) {
            if (l == null || l.productName() == null || l.productName().isBlank()) continue;
            int asked = l.asked() == null ? 0 : l.asked();
            if (asked < 0 || asked > MAX_QTY) throw new IllegalArgumentException("A quantity must be a number from 0 to " + MAX_QTY + ".");
            if (asked == 0) continue;
            Integer on = l.onLorry();
            if (on != null && (on < 0 || on > MAX_QTY)) throw new IllegalArgumentException("A lorry count must be a number from 0 to " + MAX_QTY + ".");
            LoadRequestLine made = r.addLine(clean(l.productName(), 200, "A product name is missing."), asked, on);
            if (l.price() != null && l.price() > 0 && l.price() < 1_000_000) made.setPrice(java.math.BigDecimal.valueOf(l.price()).setScale(2, java.math.RoundingMode.HALF_UP));
        }
        if (r.getLines().isEmpty()) throw new IllegalArgumentException("Add at least one product with a quantity.");
    }

    /** A new request for the same lorry and day replaces an earlier one that nobody approved yet. */
    private void replaceEarlierNew(LoadRequest incoming) {
        for (LoadRequest ex : requests.findByForDateBetweenOrderByForDateDescIdDesc(incoming.getForDate(), incoming.getForDate())) {
            if (ex.getVehicleCode().equals(incoming.getVehicleCode()) && ex.isLoad() && LoadRequest.NEW.equals(ex.getStatus())) ex.cancel();
        }
    }

    /** value of the approved quantities at the known selling prices; null when no line has a price */
    static Double valueOf(LoadRequest r) {
        java.math.BigDecimal t = java.math.BigDecimal.ZERO; boolean any = false;
        for (LoadRequestLine l : r.getLines()) if (l.getPrice() != null && l.getApproved() > 0) { any = true; t = t.add(l.getPrice().multiply(java.math.BigDecimal.valueOf(l.getApproved()))); }
        return any ? t.setScale(2, java.math.RoundingMode.HALF_UP).doubleValue() : null;
    }

    /** true when every line that is being loaded has a price, so the value is the whole load and not a part of it */
    static boolean valueComplete(LoadRequest r) {
        for (LoadRequestLine l : r.getLines()) if (l.getApproved() > 0 && l.getPrice() == null) return false;
        return true;
    }

    static long packs(LoadRequest r) {
        long t = 0;
        for (LoadRequestLine l : r.getLines()) t += l.getApproved();
        return t;
    }

    static String hashOf(LoadRequest r) {
        StringBuilder sb = new StringBuilder(r.getVehicleCode()).append('|').append(r.getForDate());
        for (LoadRequestLine l : r.getLines()) if (l.getApproved() > 0) sb.append('\n').append(l.getProductName()).append('|').append(l.getApproved());
        if (r.isUnload()) sb.append("\nunload|").append(r.getCountedTotal());
        if (r.isRdSales()) sb.append("\nrdsales");
        if (r.isDayEnd()) sb.append("\ndayend");
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(sb.toString().getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : d) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void cancelOpenJobs(LoadRequest r, String why) {
        for (ConnectorJob j : jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.QUEUED, ConnectorJob.PREPARING, ConnectorJob.READY, ConnectorJob.BLOCKED, ConnectorJob.APPLY_REQUESTED))) {
            j.finish(ConnectorJob.CANCELLED);
            addStep(j, why);
        }
    }

    private void expireStaleAll() {
        for (ConnectorJob j : jobs.findByStatusInOrderByIdAsc(List.of(ConnectorJob.PREPARING, ConnectorJob.APPLYING, ConnectorJob.READY))) expire(j);
    }

    private void expireStale(LoadRequest r) {
        for (ConnectorJob j : jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.PREPARING, ConnectorJob.APPLYING, ConnectorJob.READY))) expire(j);
    }

    private void expire(ConnectorJob j) {
        LocalDateTime now = BusinessTime.now();
        if (ConnectorJob.PREPARING.equals(j.getStatus()) && j.getClaimedAt() != null && Duration.between(j.getClaimedAt(), now).compareTo(PREPARE_PATIENCE) > 0) {
            j.fail("The connector did not answer. Nothing was saved. Prepare it again.", false);
        } else if (ConnectorJob.APPLYING.equals(j.getStatus()) && j.getClaimedAt() != null && Duration.between(j.getClaimedAt(), now).compareTo(APPLY_PATIENCE) > 0) {
            j.fail("The connector did not report back while saving. Connect Plus may or may not have saved. Look at Connect Plus before trying again.", true);
        } else if (ConnectorJob.READY.equals(j.getStatus()) && j.getPreparedAt() != null && Duration.between(j.getPreparedAt(), now).compareTo(READY_GOOD_FOR) > 0) {
            j.finish(ConnectorJob.CANCELLED);
            addStep(j, "Prepared more than 30 minutes ago: prepare it again.");
        }
    }

    private void addStep(ConnectorJob job, String message) {
        try {
            List<Step> steps = job.getStepsJson() == null ? new ArrayList<>() : new ArrayList<>(json.readValue(job.getStepsJson(), new TypeReference<List<Step>>() { }));
            steps.add(new Step(AT.format(BusinessTime.now()), message.length() > 300 ? message.substring(0, 300) : message));
            if (steps.size() > 80) steps.remove(0);
            job.setSteps(json.writeValueAsString(steps));
        } catch (JacksonException e) {
            // a step that cannot be stored must never stop the work
        }
    }

    private static String kindOf(LoadRequest r) { return r.isReservation() ? "RESERVATION" : r.isUnload() ? "UNLOAD" : r.isRdSales() ? "RD_SALES" : r.isDayEnd() ? "DAY_END" : "LOAD"; }

    RequestOut view(LoadRequest r, String login, boolean admin) {
        List<LineOut> lines = new ArrayList<>();
        for (LoadRequestLine l : r.getLines()) lines.add(new LineOut(l.getId(), l.getLineNo(), l.getProductName(), l.getAsked(), l.getOnLorry(), l.getApproved(), l.getPrice() == null ? null : l.getPrice().doubleValue()));
        ConnectorJob latest = r.getId() == null ? null : jobs.findFirstByRequestIdOrderByIdDesc(r.getId()).orElse(null);
        return new RequestOut(r.getId(), r.getVehicleCode(), r.getForDate(), r.getRequestedBy(), r.getSource(), r.getSourceRef().isEmpty() ? null : r.getSourceRef(), r.getStatus(), kindOf(r),
                r.getApprovedBy(), r.getApprovedAt(), r.getCreatedAt(), lines, packs(r), valueOf(r), valueComplete(r), latest == null ? null : jobView(latest, r, login, admin), r.getCountedTotal());
    }

    private JobOut jobView(ConnectorJob j, LoadRequest r, String login, boolean admin) {
        Plan plan = null;
        try {
            if (j.getPlanJson() != null) {
                Map<String, Object> m = json.readValue(j.getPlanJson(), new TypeReference<Map<String, Object>>() { });
                plan = new Plan(castLines(m.get("lines")), num(m.get("packs")), dbl(m.get("amount")), strings(m.get("issues")), strings(m.get("warnings")));
            }
            List<Step> steps = j.getStepsJson() == null ? List.of() : json.readValue(j.getStepsJson(), new TypeReference<List<Step>>() { });
            boolean sameAsApprover = login != null && login.equalsIgnoreCase(r.getApprovedLogin());
            boolean can = ConnectorJob.READY.equals(j.getStatus()) && LoadRequest.APPROVED.equals(r.getStatus()) && (!sameAsApprover || admin);
            return new JobOut(j.getId(), j.getStatus(), plan, j.getError(), j.isUnsure(), steps, j.getCreatedBy(), j.getAppliedBy(), j.getOverrideNote(), j.getPreparedAt(), j.getFinishedAt(), can);
        } catch (JacksonException e) {
            return new JobOut(j.getId(), j.getStatus(), null, j.getError(), j.isUnsure(), List.of(), j.getCreatedBy(), j.getAppliedBy(), j.getOverrideNote(), j.getPreparedAt(), j.getFinishedAt(), false);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<List<Object>> castLines(Object o) { return o instanceof List<?> ? (List<List<Object>>) o : List.of(); }
    private static long num(Object o) { return o instanceof Number n ? n.longValue() : 0; }
    private static double dbl(Object o) { return o instanceof Number n ? n.doubleValue() : 0; }
    private static List<String> strings(Object o) {
        List<String> out = new ArrayList<>();
        if (o instanceof List<?> l) for (Object x : l) out.add(String.valueOf(x));
        return out;
    }
}

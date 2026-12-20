package lk.aak.agency.cashsheets;

import lk.aak.agency.connector.ConnectorJob;
import lk.aak.agency.connector.ConnectorJobRepository;
import lk.aak.agency.connector.LoadRequest;
import lk.aak.agency.connector.LoadRequestDtos.RdSalesRequest;
import lk.aak.agency.connector.LoadRequestRepository;
import lk.aak.agency.connector.LoadRequestService;
import lk.aak.agency.service.AuditLogService;
import lk.aak.agency.stocksnap.StockSnapService;
import lk.aak.agency.util.BusinessTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Daily cash sheets for the lorries. The bills a lorry carries on delivery day D are the bills of its RD sales of the bill
 * date (normally the day before). They are READ from Connect Plus by the connector through the same RD sales reading the Today
 * page uses; this service only asks for that reading and prints what came back. It never approves or saves anything.
 */
@Service
public class CashSheetService {

    public record BillOut(String no, String shop, BigDecimal value) { }

    /** state: NOT_ASKED | READING | READ | BLOCKED. */
    public record LorryOut(String code, String name, LocalDate billDate, String state, String message, Long requestId, String readAt, int billCount, BigDecimal total, List<BillOut> bills) { }

    public record SheetOut(LocalDate deliveryDate, LocalDate billDate, boolean allRead, boolean anyReading, List<LorryOut> lorries) { }

    /** The connector's own wording when the RD Sales Entry screen lists nothing (see runner/rdsales.mjs). */
    static final String NO_RD_SALES = "lists no RD sales";

    private static final List<String> ALL_JOB_STATES = List.of(ConnectorJob.QUEUED, ConnectorJob.PREPARING, ConnectorJob.READY, ConnectorJob.BLOCKED,
            ConnectorJob.APPLY_REQUESTED, ConnectorJob.APPLYING, ConnectorJob.SAVED, ConnectorJob.FAILED, ConnectorJob.CANCELLED);

    private final LoadRequestRepository requests;
    private final ConnectorJobRepository jobs;
    private final LoadRequestService loads;
    private final AuditLogService audit;
    private final ObjectMapper json;

    public CashSheetService(LoadRequestRepository requests, ConnectorJobRepository jobs, LoadRequestService loads, AuditLogService audit, ObjectMapper json) {
        this.requests = requests;
        this.jobs = jobs;
        this.loads = loads;
        this.audit = audit;
        this.json = json;
    }

    /** AV4 is the van-sales lorry: its bills are made on the road on the delivery day itself, so its sheet is for that day's bills, not the day before's. */
    static final java.util.Set<String> VAN_SALES = java.util.Set.of("MAKOLARTM-AV4");

    static LocalDate billDateFor(String code, LocalDate delivery, LocalDate billDate) {
        return VAN_SALES.contains(code) ? delivery : billDate;
    }

    static String shortName(String code) {
        if ("SMMTMAKOLA-A".equals(code)) return "SM-A";
        return code.startsWith("MAKOLARTM-") ? code.substring("MAKOLARTM-".length()) : code;
    }

    public static LocalDate defaultBillDate(LocalDate delivery) {
        return delivery.minusDays(1);
    }

    @Transactional(readOnly = true)
    public SheetOut status(LocalDate delivery, LocalDate billDate) {
        check(delivery, billDate);
        List<LorryOut> out = new ArrayList<>();
        for (String code : StockSnapService.LORRIES) out.add(lorry(code, billDateFor(code, delivery, billDate)));
        return wrap(delivery, billDate, out);
    }

    /** Asks the connector to read the bills of every lorry that has no reading yet (or of all, when refresh is true and nothing was approved yet). Nothing is saved in Connect Plus. */
    @Transactional
    public SheetOut ask(LocalDate delivery, LocalDate billDate, boolean refresh, String name, String login, boolean admin) {
        check(delivery, billDate);
        int asked = 0;
        for (String code : StockSnapService.LORRIES) {
            LocalDate bd = billDateFor(code, delivery, billDate);
            LoadRequest r = find(code, bd).orElse(null);
            if (r == null) {
                r = requests.findById(loads.createRdSales(new RdSalesRequest(code, bd), name, login, admin).id()).orElseThrow();
            }
            if (!LoadRequest.NEW.equals(r.getStatus())) continue;          // approved or saved already: its reading stays as it is
            Optional<ConnectorJob> latest = jobs.findFirstByRequestIdOrderByIdDesc(r.getId());
            boolean busy = latest.isPresent() && (ConnectorJob.QUEUED.equals(latest.get().getStatus()) || ConnectorJob.PREPARING.equals(latest.get().getStatus()));
            boolean hasReading = reading(r).isPresent();
            if (busy || (hasReading && !refresh)) continue;
            loads.prepare(r.getId(), name, login, admin);
            asked++;
        }
        audit.record("CASHSHEETS_READ_ASKED", "CashSheet", null, "delivery " + delivery + ", bill date " + billDate + ", " + asked + " lorries asked");
        return status(delivery, billDate);
    }

    @Transactional(readOnly = true)
    public byte[] pdf(LocalDate delivery, LocalDate billDate) {
        check(delivery, billDate);
        List<CashSheetPdf.LorryPages> pages = new ArrayList<>();
        for (String code : StockSnapService.LORRIES) {
            LorryOut l = lorry(code, billDateFor(code, delivery, billDate));
            pages.add(new CashSheetPdf.LorryPages(code, l.name(), l.billDate(), "READ".equals(l.state()),
                    l.bills().stream().map(b -> new CashSheetPdf.Bill(b.no(), b.shop(), b.value())).toList()));
        }
        return CashSheetPdf.render(delivery, billDate, pages);
    }

    // ------------------------------------------------------------------ reading the bills of one lorry

    private void check(LocalDate delivery, LocalDate billDate) {
        if (delivery == null || billDate == null) throw new IllegalArgumentException("Choose the delivery day and the bill date.");
        if (billDate.isAfter(delivery)) throw new IllegalArgumentException("The bill date cannot be after the delivery day.");
        if (delivery.isAfter(BusinessTime.today().plusDays(1))) throw new IllegalArgumentException("That delivery day is too far ahead.");
    }

    private SheetOut wrap(LocalDate delivery, LocalDate billDate, List<LorryOut> out) {
        return new SheetOut(delivery, billDate, out.stream().allMatch(l -> "READ".equals(l.state())), out.stream().anyMatch(l -> "READING".equals(l.state())), out);
    }

    private Optional<LoadRequest> find(String code, LocalDate billDate) {
        return requests.findByForDateBetweenOrderByForDateDescIdDesc(billDate, billDate).stream()
                .filter(x -> x.isRdSales() && x.getVehicleCode().equals(code) && !LoadRequest.CANCELLED.equals(x.getStatus())).findFirst();
    }

    /** The newest job of this request that holds a bill list. */
    private Optional<ConnectorJob> reading(LoadRequest r) {
        return jobs.findByRequestIdAndStatusIn(r.getId(), ALL_JOB_STATES).stream()
                .filter(j -> j.getPlanJson() != null && j.getPlanJson().contains("\"lines\"") && !ConnectorJob.FAILED.equals(j.getStatus()) && !ConnectorJob.BLOCKED.equals(j.getStatus()) && issues(j.getPlanJson()).isEmpty())
                .max(Comparator.comparing(ConnectorJob::getId));
    }

    private LorryOut lorry(String code, LocalDate billDate) {
        String name = shortName(code);
        LoadRequest r = find(code, billDate).orElse(null);
        if (r == null) return new LorryOut(code, name, billDate, "NOT_ASKED", "Not read yet.", null, null, 0, BigDecimal.ZERO, List.of());
        Optional<ConnectorJob> latest = jobs.findFirstByRequestIdOrderByIdDesc(r.getId());
        Optional<ConnectorJob> read = reading(r);
        // a newer job that is still reading takes precedence over an older reading
        if (latest.isPresent() && (ConnectorJob.QUEUED.equals(latest.get().getStatus()) || ConnectorJob.PREPARING.equals(latest.get().getStatus())) && read.isEmpty())
            return new LorryOut(code, name, billDate, "READING", "Reading the bills from Connect Plus…", r.getId(), null, 0, BigDecimal.ZERO, List.of());
        if (read.isEmpty()) {
            if (latest.isPresent() && (ConnectorJob.BLOCKED.equals(latest.get().getStatus()) || ConnectorJob.FAILED.equals(latest.get().getStatus()))) {
                List<String> why = latest.get().getPlanJson() == null ? List.of() : issues(latest.get().getPlanJson());
                // Connect Plus itself answered "no RD sales for this lorry and day": that is a reading (an empty day, e.g. van sales early in the morning), not a failure
                if (why.size() == 1 && why.get(0).contains(NO_RD_SALES))
                    return new LorryOut(code, name, billDate, "READ", "Connect Plus has no bills for this lorry on this day yet.", r.getId(), null, 0, BigDecimal.ZERO, List.of());
                String msg = !why.isEmpty() ? String.join(" ", why) : latest.get().getError() == null ? "The reading was blocked." : latest.get().getError();
                return new LorryOut(code, name, billDate, "BLOCKED", msg, r.getId(), null, 0, BigDecimal.ZERO, List.of());
            }
            return new LorryOut(code, name, billDate, "NOT_ASKED", "Not read yet.", r.getId(), null, 0, BigDecimal.ZERO, List.of());
        }
        List<BillOut> bills = parse(read.get().getPlanJson());
        BigDecimal total = bills.stream().map(BillOut::value).reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean again = latest.isPresent() && (ConnectorJob.QUEUED.equals(latest.get().getStatus()) || ConnectorJob.PREPARING.equals(latest.get().getStatus()));
        String at = read.get().getPreparedAt() == null ? null : read.get().getPreparedAt().toString();
        return new LorryOut(code, name, billDate, "READ", again ? "Read earlier; reading again…" : bills.isEmpty() ? "Read: no bills for this day." : "Read.", r.getId(), at, bills.size(), total, bills);
    }

    /** Problems the connector reported with a reading (signed out, screen differs...). A reading with problems is never used for the sheets. */
    private List<String> issues(String planJson) {
        try {
            Map<String, Object> plan = json.readValue(planJson, new TypeReference<Map<String, Object>>() { });
            List<String> out = new ArrayList<>();
            if (plan.get("issues") instanceof List<?> l) for (Object o : l) out.add(String.valueOf(o));
            return out;
        } catch (JacksonException | ClassCastException e) {
            return List.of("The reading could not be understood.");
        }
    }

    private List<BillOut> parse(String planJson) {
        List<BillOut> out = new ArrayList<>();
        try {
            Map<String, Object> plan = json.readValue(planJson, new TypeReference<Map<String, Object>>() { });
            if (!(plan.get("lines") instanceof List<?> raw)) return out;
            for (Object o : raw) {
                if (!(o instanceof List<?> row) || row.size() < 2) continue;
                String label = String.valueOf(row.get(0)).trim();
                BigDecimal v;
                try { v = new BigDecimal(String.valueOf(row.get(1))).setScale(2, RoundingMode.HALF_UP); } catch (NumberFormatException e) { continue; }
                if (label.isEmpty()) continue;
                int sp = label.indexOf(' ');
                out.add(new BillOut(sp < 0 ? label : label.substring(0, sp), sp < 0 ? "" : label.substring(sp + 1).trim(), v));
            }
        } catch (JacksonException | ClassCastException e) {
            return new ArrayList<>();
        }
        return out;
    }
}

package lk.aak.agency.creditbills;

import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import lk.aak.agency.connector.ConnectorJob;
import lk.aak.agency.connector.ConnectorJobRepository;
import lk.aak.agency.connector.LoadRequest;
import lk.aak.agency.connector.LoadRequestRepository;
import lk.aak.agency.creditbills.CreditBillDtos.*;
import lk.aak.agency.service.AuditLogService;
import lk.aak.agency.util.BusinessTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Credit-bill follow-up. Bills come ONLY from an RD sales step that was saved in Connect Plus as credit (the saved reading), so this list always
 * agrees with Connect Plus. Payments are recorded here by a person; nothing here moves cash-flow figures and nothing here writes to Connect Plus.
 */
@Service
@Transactional
public class CreditBillService {

    static final Set<String> METHODS = Set.of("CASH", "CHEQUE", "BANK", "OTHER");

    private final CreditBillRepository bills;
    private final CreditBillPaymentRepository payments;
    private final LoadRequestRepository requests;
    private final ConnectorJobRepository jobs;
    private final AuditLogService audit;
    private final ObjectMapper json;

    public CreditBillService(CreditBillRepository bills, CreditBillPaymentRepository payments, LoadRequestRepository requests, ConnectorJobRepository jobs, AuditLogService audit, ObjectMapper json) {
        this.bills = bills;
        this.payments = payments;
        this.requests = requests;
        this.jobs = jobs;
        this.audit = audit;
        this.json = json;
    }

    // ------------------------------------------------------------------ capture (from a saved RD sales step)

    /** Adds the bills of a saved RD sales reading. Safe to run again: a bill that is already there is left alone. Returns how many were added. */
    public int capture(LoadRequest r, String planJson) {
        if (r == null || !r.isRdSales() || planJson == null || planJson.isBlank()) return 0;
        List<List<Object>> lines;
        try {
            Map<String, Object> plan = json.readValue(planJson, new TypeReference<Map<String, Object>>() { });
            Object l = plan.get("lines");
            if (!(l instanceof List<?> raw)) return 0;
            lines = new ArrayList<>();
            for (Object o : raw) if (o instanceof List<?> row && row.size() >= 2) lines.add(new ArrayList<>(row));
        } catch (JacksonException | ClassCastException e) {
            return 0;
        }
        int added = 0;
        for (List<Object> row : lines) {
            String label = String.valueOf(row.get(0)).trim();
            BigDecimal net;
            try { net = new BigDecimal(String.valueOf(row.get(1))).setScale(2, RoundingMode.HALF_UP); } catch (NumberFormatException e) { continue; }
            if (label.isEmpty() || net.signum() <= 0) continue;
            int sp = label.indexOf(' ');
            String billNo = clip(sp < 0 ? label : label.substring(0, sp), 40), shop = clip(sp < 0 ? "" : label.substring(sp + 1).trim(), 160);
            if (bills.existsByVehicleCodeAndBillDateAndBillNo(r.getVehicleCode(), r.getForDate(), billNo)) continue;
            bills.save(new CreditBill(billNo, shop, r.getVehicleCode(), r.getForDate(), net, r.getId()));
            added++;
        }
        if (added > 0) audit.recordAs("system", "CREDIT_BILLS_CAPTURED", "LoadRequest", r.getId(), added + " bills for " + r.getVehicleCode() + " " + r.getForDate());
        return added;
    }

    /** For RD sales that were saved before this list existed (or if a capture was missed): look at every saved RD sales step and add what is missing. */
    public BackfillOut backfill(String by) {
        int looked = 0, added = 0;
        for (LoadRequest r : requests.findAll()) {
            if (!r.isRdSales() || !LoadRequest.SAVED.equals(r.getStatus())) continue;
            Optional<ConnectorJob> j = jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.SAVED)).stream().max(Comparator.comparing(ConnectorJob::getId));
            if (j.isEmpty()) continue;
            looked++;
            added += capture(r, j.get().getPlanJson());
        }
        audit.recordAs(by, "CREDIT_BILLS_BACKFILL", "CreditBill", null, looked + " saved RD sales looked at, " + added + " bills added");
        return new BackfillOut(looked, added);
    }

    /**
     * The bills of an RD sales reading were confirmed as credit in Connect Plus by a person OUTSIDE this system (not through its Save).
     * A person says so; the bills come from the reading this system took, never from typing. Safe to run again.
     */
    public BackfillOut captureFromReading(Long requestId, boolean confirmedAsCredit, String by) {
        if (!confirmedAsCredit) throw new IllegalArgumentException("Say that these bills were confirmed as credit in Connect Plus.");
        LoadRequest r = requests.findById(requestId).orElseThrow(() -> new NoSuchElementException("That request was not found."));
        if (!r.isRdSales()) throw new IllegalArgumentException("Only an RD sales request has bills.");
        ConnectorJob j = jobs.findByRequestIdAndStatusIn(r.getId(), List.of(ConnectorJob.SAVED, ConnectorJob.READY, ConnectorJob.CANCELLED)).stream()
                .filter(x -> x.getPlanJson() != null && x.getPlanJson().contains("\"lines\"")).max(Comparator.comparing(ConnectorJob::getId))
                .orElseThrow(() -> new IllegalArgumentException("No reading of these bills exists."));
        try {
            Map<String, Object> plan = json.readValue(j.getPlanJson(), new TypeReference<Map<String, Object>>() { });
            if (plan.get("issues") instanceof List<?> issues && !issues.isEmpty()) throw new IllegalArgumentException("The reading had problems, so its bills cannot be used.");
        } catch (JacksonException e) {
            throw new IllegalArgumentException("The reading could not be understood.");
        }
        int added = capture(r, j.getPlanJson());
        audit.recordAs(by, "CREDIT_BILLS_FROM_READING", "LoadRequest", r.getId(), by + " said these were confirmed as credit in Connect Plus outside this system; " + added + " bills added for " + r.getVehicleCode() + " " + r.getForDate());
        return new BackfillOut(1, added);
    }

    // ------------------------------------------------------------------ people

    @Transactional(readOnly = true)
    public List<BillOut> list(String state, String vehicle, String q) {
        List<CreditBill> found = "all".equalsIgnoreCase(state) ? bills.findAllByOrderByBillDateDescIdDesc()
                : "paid".equalsIgnoreCase(state) ? bills.findAllByOrderByBillDateDescIdDesc().stream().filter(b -> CreditBill.PAID.equals(b.getStatus())).toList()
                : bills.findByStatusInOrderByBillDateAscIdAsc(List.of(CreditBill.OPEN, CreditBill.PARTLY_PAID));
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        LocalDate today = BusinessTime.today();
        List<BillOut> out = new ArrayList<>();
        for (CreditBill b : found) {
            if (vehicle != null && !vehicle.isBlank() && !vehicle.equals(b.getVehicleCode())) continue;
            if (!needle.isEmpty() && !(b.getShopName().toLowerCase(Locale.ROOT).contains(needle) || b.getBillNo().toLowerCase(Locale.ROOT).contains(needle))) continue;
            out.add(view(b, today));
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Summary summary() {
        LocalDate today = BusinessTime.today();
        List<CreditBill> open = bills.findByStatusInOrderByBillDateAscIdAsc(List.of(CreditBill.OPEN, CreditBill.PARTLY_PAID));
        BigDecimal total = BigDecimal.ZERO, collected = BigDecimal.ZERO;
        Map<String, BigDecimal[]> byShop = new TreeMap<>();      // [outstanding, <=7, 8-14, 15-30, >30]
        Map<String, Object[]> shopMeta = new HashMap<>();        // [count, oldest]
        Map<String, Object[]> byLorry = new TreeMap<>();
        BigDecimal[] all = zeros();
        for (CreditBill b : open) {
            BigDecimal o = b.outstanding();
            long days = Math.max(0, ChronoUnit.DAYS.between(b.getBillDate(), today));
            total = total.add(o);
            int slot = bucket(days);
            all[slot] = all[slot].add(o);
            BigDecimal[] s = byShop.computeIfAbsent(b.getShopName(), k -> zeros());
            s[0] = s[0].add(o); s[slot] = s[slot].add(o);
            Object[] meta = shopMeta.computeIfAbsent(b.getShopName(), k -> new Object[]{0, 0L});
            meta[0] = (int) meta[0] + 1; meta[1] = Math.max((long) meta[1], days);
            Object[] l = byLorry.computeIfAbsent(b.getVehicleCode(), k -> new Object[]{0, BigDecimal.ZERO});
            l[0] = (int) l[0] + 1; l[1] = ((BigDecimal) l[1]).add(o);
        }
        for (CreditBill b : bills.findAll()) collected = collected.add(b.getPaidAmount());
        List<ShopOut> shops = new ArrayList<>();
        for (var e : byShop.entrySet()) {
            BigDecimal[] s = e.getValue(); Object[] meta = shopMeta.get(e.getKey());
            shops.add(new ShopOut(e.getKey(), (int) meta[0], s[0], (long) meta[1], new Ageing(s[1], s[2], s[3], s[4])));
        }
        shops.sort(Comparator.comparing(ShopOut::outstanding).reversed());
        List<LorryOut> lorries = new ArrayList<>();
        for (var e : byLorry.entrySet()) lorries.add(new LorryOut(e.getKey(), (int) e.getValue()[0], (BigDecimal) e.getValue()[1]));
        return new Summary(today, open.size(), total, collected, new Ageing(all[1], all[2], all[3], all[4]), lorries, shops);
    }

    public BillOut pay(Long billId, PaymentIn in, String by) {
        CreditBill b = bills.findById(billId).orElseThrow(() -> new NoSuchElementException("That bill was not found."));
        if (in == null || in.amount() == null) throw new IllegalArgumentException("Write the amount received.");
        BigDecimal amount = in.amount().setScale(2, RoundingMode.HALF_UP);
        if (amount.signum() <= 0) throw new IllegalArgumentException("The amount must be more than zero.");
        if (amount.compareTo(b.outstanding()) > 0) throw new IllegalArgumentException("That is more than is still owed on this bill (" + b.outstanding().toPlainString() + ").");
        String method = in.method() == null ? "" : in.method().trim().toUpperCase(Locale.ROOT);
        if (!METHODS.contains(method)) throw new IllegalArgumentException("Choose how it was paid: cash, cheque, bank or other.");
        LocalDate received = in.receivedOn() == null ? BusinessTime.today() : in.receivedOn();
        if (received.isAfter(BusinessTime.today())) throw new IllegalArgumentException("The day money was received cannot be in the future.");
        if (received.isBefore(b.getBillDate())) throw new IllegalArgumentException("Money cannot be received before the bill date (" + b.getBillDate() + ").");
        String chequeNo = in.chequeNo() == null ? null : in.chequeNo().trim();
        if ("CHEQUE".equals(method)) {
            if (chequeNo == null || chequeNo.isEmpty()) throw new IllegalArgumentException("Write the cheque number.");
            if (in.chequeDate() == null) throw new IllegalArgumentException("Write the date on the cheque.");
        } else { chequeNo = null; }
        CreditBillPayment p = new CreditBillPayment(b, amount, method, chequeNo, "CHEQUE".equals(method) ? in.chequeDate() : null, received, clip(in.note(), 300), by);
        b.add(p);
        payments.save(p);
        audit.recordAs(by, "CREDIT_PAYMENT", "CreditBill", b.getId(), method + " " + amount.toPlainString() + " on bill " + b.getBillNo() + " (" + b.getShopName() + ")");
        return view(b, BusinessTime.today());
    }

    public BillOut reverse(Long paymentId, ReverseIn in, String by) {
        CreditBillPayment p = payments.findById(paymentId).orElseThrow(() -> new NoSuchElementException("That payment was not found."));
        if (p.isReversed()) throw new IllegalArgumentException("That payment was already reversed.");
        String why = in == null || in.reason() == null ? "" : in.reason().trim();
        if (why.length() < 3) throw new IllegalArgumentException("Write why this payment is being reversed.");
        p.reverse(by, clip(why, 300));
        p.getBill().recalculate();
        audit.recordAs(by, "CREDIT_PAYMENT_REVERSED", "CreditBill", p.getBill().getId(), p.getAmount().toPlainString() + ": " + why);
        return view(p.getBill(), BusinessTime.today());
    }

    // ------------------------------------------------------------------ helpers

    private static BigDecimal[] zeros() { BigDecimal[] z = new BigDecimal[5]; Arrays.fill(z, BigDecimal.ZERO); return z; }

    private static int bucket(long days) { return days <= 7 ? 1 : days <= 14 ? 2 : days <= 30 ? 3 : 4; }

    private static String clip(String s, int max) {
        if (s == null) return null;
        String t = s.trim();
        return t.length() > max ? t.substring(0, max) : t;
    }

    private BillOut view(CreditBill b, LocalDate today) {
        List<PaymentOut> ps = new ArrayList<>();
        for (CreditBillPayment p : b.getPayments())
            ps.add(new PaymentOut(p.getId(), p.getAmount(), p.getMethod(), p.getChequeNo(), p.getChequeDate(), p.getReceivedOn(), p.getNote(), p.getRecordedBy(), p.getRecordedAt(), p.isReversed(), p.getReversedBy(), p.getReversedAt(), p.getReversalNote()));
        return new BillOut(b.getId(), b.getBillNo(), b.getShopName(), b.getVehicleCode(), b.getBillDate(), b.getNetAmount(), b.getPaidAmount(), b.outstanding(), b.getStatus(), Math.max(0, ChronoUnit.DAYS.between(b.getBillDate(), today)), ps);
    }
}

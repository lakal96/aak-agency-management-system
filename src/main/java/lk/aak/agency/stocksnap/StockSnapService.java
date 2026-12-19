package lk.aak.agency.stocksnap;

import lk.aak.agency.service.AuditLogService;
import lk.aak.agency.stocksnap.StockSnapDtos.*;
import lk.aak.agency.util.BusinessTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.util.*;

/**
 * AAK's own read-only copy of Connect Plus stock. A reading is stored as it came (never edited), stamped with the time it was taken.
 * Check 1 (reading check): the lines must add up to the total the screen showed. If not, the reading is PARTIAL, is never used as "latest",
 * and a difference is put on the "needs a look" list. Each reading also records how far it moved from the previous good reading of the same place.
 */
@Service
@Transactional
public class StockSnapService {

    public static final String MAIN_STORES = "MAIN_STORES";
    public static final List<String> LORRIES = List.of("MAKOLARTM-A", "MAKOLARTM-AV2", "MAKOLARTM-AV3", "MAKOLARTM-AV4", "SMMTMAKOLA-A");
    static final Duration STALE_AFTER = Duration.ofHours(6);
    static final int MAX_LINES = 2000;
    static final long MAX_PACKS = 100_000_000L;

    private final StockSnapshotRepository snaps;
    private final DayFlagsRepository flags;
    private final StockDifferenceRepository diffs;
    private final AuditLogService audit;

    public StockSnapService(StockSnapshotRepository snaps, DayFlagsRepository flags, StockDifferenceRepository diffs, AuditLogService audit) {
        this.snaps = snaps;
        this.flags = flags;
        this.diffs = diffs;
        this.audit = audit;
    }

    static List<String> scopes() {
        List<String> l = new ArrayList<>();
        l.add(MAIN_STORES);
        l.addAll(LORRIES);
        return l;
    }

    // ------------------------------------------------------------------ from the connector

    public SnapshotOut record(SnapshotIn in) {
        if (in == null || in.scope() == null || !scopes().contains(in.scope())) throw new IllegalArgumentException("Unknown place. Use MAIN_STORES or a lorry code.");
        if (in.asOfDate() == null) throw new IllegalArgumentException("The day of the reading is missing.");
        if (in.asOfDate().isAfter(BusinessTime.today().plusDays(1))) throw new IllegalArgumentException("A reading cannot be from the future.");
        if (in.sourceScreen() == null || in.sourceScreen().isBlank()) throw new IllegalArgumentException("Say which Connect Plus screen this came from.");
        if (in.totalPacks() == null || in.totalPacks() < 0 || in.totalPacks() > MAX_PACKS) throw new IllegalArgumentException("The total packs is missing or not a sensible number.");
        if (in.lines() == null || in.lines().isEmpty()) throw new IllegalArgumentException("A reading needs its product lines.");
        if (in.lines().size() > MAX_LINES) throw new IllegalArgumentException("Too many product lines (" + MAX_LINES + " at most).");

        long sum = 0;
        BigDecimal sellingSum = BigDecimal.ZERO;
        boolean allPriced = true;
        for (SnapLine l : in.lines()) {
            if (l == null || l.productName() == null || l.productName().isBlank()) throw new IllegalArgumentException("A product name is missing.");
            if (l.packs() == null || l.packs() < 0 || l.packs() > MAX_PACKS) throw new IllegalArgumentException("Packs for " + l.productName() + " must be a number from 0 up.");
            if ((l.sellingPrice() != null && l.sellingPrice() < 0) || (l.costPrice() != null && l.costPrice() < 0)) throw new IllegalArgumentException("A price cannot be negative.");
            sum += l.packs();
            if (l.sellingPrice() == null) allPriced = false;
            else sellingSum = sellingSum.add(money(l.sellingPrice()).multiply(BigDecimal.valueOf(l.packs())));
        }
        BigDecimal totalSelling = in.totalSelling() != null ? money(in.totalSelling()) : allPriced ? sellingSum.setScale(2, RoundingMode.HALF_UP) : null;
        boolean adds = sum == in.totalPacks();
        String note = adds ? null : "The lines add up to " + sum + " packs but the screen total says " + in.totalPacks() + ".";

        StockSnapshot previous = snaps.findFirstByScopeAndStatusOrderByIdDesc(in.scope(), StockSnapshot.OK).orElse(null);
        Long delta = previous == null || !adds ? null : in.totalPacks() - previous.getTotalPacks();
        StockSnapshot s = new StockSnapshot(in.scope(), in.asOfDate(), clip(in.sourceScreen().trim(), 80), in.totalPacks(), totalSelling,
                in.totalCost() == null ? null : money(in.totalCost()), adds ? StockSnapshot.OK : StockSnapshot.PARTIAL, note, previous == null ? null : previous.getId(), delta);
        for (SnapLine l : in.lines()) s.addLine(clip(l.productName().trim(), 200), l.packs(), l.sellingPrice() == null ? null : money(l.sellingPrice()), l.costPrice() == null ? null : money(l.costPrice()));
        snaps.save(s);
        if (!adds) diffs.save(new StockDifference(in.scope(), "READING", "A reading of " + label(in.scope()) + " does not add up. It was kept but is not used as the latest figure.", String.valueOf(in.totalPacks()), String.valueOf(sum), s.getId()));
        audit.recordAs("connector", "STOCK_SNAPSHOT", "StockSnapshot", s.getId(), in.scope() + " " + s.getStatus() + " " + in.totalPacks() + " packs");
        return out(s, true);
    }

    public int recordDay(DayIn in) {
        if (in == null || in.forDate() == null || in.vehicles() == null || in.vehicles().isEmpty()) throw new IllegalArgumentException("A day and its vehicles are needed.");
        if (in.vehicles().size() > 20) throw new IllegalArgumentException("Too many vehicles.");
        int n = 0;
        for (VehicleFlags v : in.vehicles()) {
            if (v == null || v.vehicle() == null || !LORRIES.contains(v.vehicle())) throw new IllegalArgumentException("Unknown vehicle.");
            DayFlags d = flags.findByForDateAndVehicleCode(in.forDate(), v.vehicle()).orElseGet(() -> new DayFlags(in.forDate(), v.vehicle()));
            d.set(v.loading(), v.reservation(), v.unloading(), v.rdSales(), in.dayEnd());
            flags.save(d);
            n++;
        }
        return n;
    }

    // ------------------------------------------------------------------ for the page

    @Transactional(readOnly = true)
    public Overview overview() {
        List<ScopeOut> out = new ArrayList<>();
        Map<String, Long> open = new HashMap<>();
        for (StockDifference d : diffs.findByStatusOrderByIdDesc(StockDifference.OPEN)) open.merge(d.getScope(), 1L, Long::sum);
        for (String scope : scopes()) {
            StockSnapshot good = snaps.findFirstByScopeAndStatusOrderByIdDesc(scope, StockSnapshot.OK).orElse(null);
            List<StockSnapshot> recent = snaps.findTop50ByScopeOrderByIdDesc(scope);
            String latestStatus = recent.isEmpty() ? null : recent.get(0).getStatus();
            out.add(new ScopeOut(scope, good == null ? null : out(good, false), latestStatus, open.getOrDefault(scope, 0L)));
        }
        return new Overview(out, open.values().stream().mapToLong(Long::longValue).sum());
    }

    @Transactional(readOnly = true)
    public SnapshotOut snapshot(Long id) {
        return out(snaps.findById(id).orElseThrow(() -> new NoSuchElementException("That reading was not found.")), true);
    }

    @Transactional(readOnly = true)
    public List<SnapshotOut> history(String scope) {
        if (!scopes().contains(scope)) throw new IllegalArgumentException("Unknown place.");
        List<SnapshotOut> l = new ArrayList<>();
        for (StockSnapshot s : snaps.findTop50ByScopeOrderByIdDesc(scope)) l.add(out(s, false));
        return l;
    }

    @Transactional(readOnly = true)
    public List<DifferenceOut> differences(boolean onlyOpen) {
        List<DifferenceOut> l = new ArrayList<>();
        for (StockDifference d : onlyOpen ? diffs.findByStatusOrderByIdDesc(StockDifference.OPEN) : diffs.findTop200ByOrderByIdDesc())
            l.add(new DifferenceOut(d.getId(), d.getFoundAt(), d.getScope(), d.getKind(), d.getWhat(), d.getExpected(), d.getFound(), d.getSnapshotId(), d.getStatus(), d.getExplainedBy(), d.getExplanation(), d.getClosedAt()));
        return l;
    }

    public DifferenceOut explain(Long id, Explain in, String by) {
        StockDifference d = diffs.findById(id).orElseThrow(() -> new NoSuchElementException("That difference was not found."));
        if (in == null || in.status() == null || !(StockDifference.EXPLAINED.equals(in.status()) || StockDifference.FIXED.equals(in.status()))) throw new IllegalArgumentException("Say whether it is EXPLAINED or FIXED.");
        if (in.explanation() == null || in.explanation().trim().length() < 3) throw new IllegalArgumentException("Write a short explanation.");
        if (!StockDifference.OPEN.equals(d.getStatus())) throw new IllegalArgumentException("This one is already closed.");
        d.close(in.status(), by, in.explanation().trim());
        audit.record("STOCK_DIFFERENCE_CLOSE", "StockDifference", d.getId(), in.status() + ": " + d.getWhat());
        return new DifferenceOut(d.getId(), d.getFoundAt(), d.getScope(), d.getKind(), d.getWhat(), d.getExpected(), d.getFound(), d.getSnapshotId(), d.getStatus(), d.getExplainedBy(), d.getExplanation(), d.getClosedAt());
    }

    @Transactional(readOnly = true)
    public List<DayOut> days(LocalDate from, LocalDate to) {
        List<DayOut> l = new ArrayList<>();
        for (DayFlags d : flags.findByForDateBetweenOrderByForDateDescVehicleCodeAsc(from, to))
            l.add(new DayOut(d.getForDate(), d.getVehicleCode(), d.isLoading(), d.isReservation(), d.isUnloading(), d.isRdSales(), d.isDayEnd(), d.getReadAt()));
        return l;
    }

    // ------------------------------------------------------------------ helpers

    private SnapshotOut out(StockSnapshot s, boolean withLines) {
        long age = Math.max(0, Duration.between(s.getTakenAt(), BusinessTime.now()).toMinutes());
        List<LineOut> lines = new ArrayList<>();
        if (withLines) for (StockSnapshotLine l : s.getLines()) lines.add(new LineOut(l.getProductName(), l.getPacks(), l.getSellingPrice() == null ? null : l.getSellingPrice().doubleValue(), l.getCostPrice() == null ? null : l.getCostPrice().doubleValue()));
        return new SnapshotOut(s.getId(), s.getScope(), s.getTakenAt(), s.getAsOfDate(), s.getSourceScreen(), s.getTotalPacks(), s.getTotalSelling() == null ? null : s.getTotalSelling().doubleValue(),
                s.getTotalCost() == null ? null : s.getTotalCost().doubleValue(), s.getStatus(), s.getNote(), s.getDeltaPacks(), age, age > STALE_AFTER.toMinutes(), lines);
    }

    private static BigDecimal money(double v) { return BigDecimal.valueOf(v).setScale(2, RoundingMode.HALF_UP); }
    private static String clip(String s, int n) { return s.substring(0, Math.min(n, s.length())); }
    private static String label(String scope) { return MAIN_STORES.equals(scope) ? "Main Stores" : scope; }
}

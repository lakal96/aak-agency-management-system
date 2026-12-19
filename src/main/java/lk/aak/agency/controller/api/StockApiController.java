package lk.aak.agency.controller.api;

import lk.aak.agency.stocksnap.StockSnapDtos.*;
import lk.aak.agency.stocksnap.StockSnapService;
import lk.aak.agency.util.BusinessTime;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** The owner's view of AAK's own copy of Connect Plus stock. ADMIN and OFFICE only (see ApiSecurityConfig). Read only except for explaining a difference. */
@RestController
@RequestMapping("/api/v1/stock")
public class StockApiController {

    private final StockSnapService service;

    public StockApiController(StockSnapService service) {
        this.service = service;
    }

    @GetMapping("/overview")
    public Overview overview() {
        return service.overview();
    }

    @GetMapping("/snapshots/{id}")
    public SnapshotOut snapshot(@PathVariable Long id) {
        return service.snapshot(id);
    }

    @GetMapping("/history")
    public List<SnapshotOut> history(@RequestParam String scope) {
        return service.history(scope);
    }

    @GetMapping("/differences")
    public List<DifferenceOut> differences(@RequestParam(defaultValue = "true") boolean open) {
        return service.differences(open);
    }

    @PostMapping("/differences/{id}/close")
    public DifferenceOut close(@PathVariable Long id, @RequestBody Explain body, Authentication a) {
        return service.explain(id, body, a.getName());
    }

    @GetMapping("/days")
    public List<DayOut> days(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        LocalDate t = to == null ? BusinessTime.today() : to;
        return service.days(from == null ? t.minusDays(7) : from, t);
    }
}

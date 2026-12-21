package lk.aak.agency.controller.api;

import lk.aak.agency.connector.LoadRequestDtos.*;
import lk.aak.agency.connector.LoadRequestService;
import lk.aak.agency.util.BusinessTime;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;
import java.util.List;

/** Load requests for the owner and the office: look at them, fix the quantities, approve, ask for a preparation, press Save. Roles are fixed in ApiSecurityConfig. */
@RestController
@RequestMapping("/api/v1/load-requests")
public class LoadRequestApiController {

    private final LoadRequestService service;

    public LoadRequestApiController(LoadRequestService service) {
        this.service = service;
    }

    private static boolean admin(Authentication a) {
        return a.getAuthorities().stream().anyMatch(x -> "ROLE_ADMIN".equals(x.getAuthority()));
    }

    @GetMapping
    public List<RequestOut> list(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to, Authentication a) {
        LocalDate today = BusinessTime.today();
        return service.list(from == null ? today.minusDays(7) : from, to == null ? today.plusDays(3) : to, a.getName(), admin(a));
    }

    @GetMapping("/connector-status")
    public ConnectorStatus connectorStatus() {
        return service.connectorStatus();
    }

    @GetMapping("/{id}")
    public RequestOut get(@PathVariable Long id, Authentication a) {
        return service.get(id, a.getName(), admin(a));
    }

    @PostMapping
    public RequestOut create(@RequestBody CreateRequest request, Authentication a) {
        return service.create(request, a.getName());
    }

    @PutMapping("/{id}/lines")
    public RequestOut lines(@PathVariable Long id, @RequestBody ApprovedLines body, Authentication a) {
        return service.setApproved(id, body, a.getName(), admin(a));
    }

    @PostMapping("/{id}/approve")
    public RequestOut approve(@PathVariable Long id, Authentication a) {
        return service.approve(id, a.getName(), a.getName(), admin(a));
    }

    @PostMapping("/{id}/fit-to-stock")
    public FitOut fitToStock(@PathVariable Long id, Authentication a) {
        return service.fitToStock(id, a.getName(), admin(a));
    }

    @PostMapping("/{id}/reopen")
    public RequestOut reopen(@PathVariable Long id, Authentication a) {
        return service.reopen(id, a.getName(), admin(a));
    }

    @PostMapping("/{id}/prepare")
    public RequestOut prepare(@PathVariable Long id, Authentication a) {
        return service.prepare(id, a.getName(), a.getName(), admin(a));
    }

    @PostMapping("/{id}/apply")
    public RequestOut apply(@PathVariable Long id, @RequestBody ApplyRequest body, Authentication a) {
        return service.apply(id, body, a.getName(), a.getName(), admin(a));
    }

    @PostMapping("/reservation")
    public RequestOut createReservation(@RequestBody ReservationRequest body, Authentication a) {
        return service.createReservation(body, a.getName(), a.getName(), admin(a));
    }

    @PostMapping("/unload")
    public RequestOut createUnload(@RequestBody UnloadRequest body, Authentication a) {
        return service.createUnload(body, a.getName(), a.getName(), admin(a));
    }

    @PostMapping("/rd-sales")
    public RequestOut createRdSales(@RequestBody RdSalesRequest body, Authentication a) {
        return service.createRdSales(body, a.getName(), a.getName(), admin(a));
    }

    @PostMapping("/day-end")
    public RequestOut createDayEnd(@RequestBody DayEndRequest body, Authentication a) {
        return service.createDayEnd(body, a.getName(), a.getName(), admin(a));
    }

    @PutMapping("/{id}/count")
    public RequestOut setCount(@PathVariable Long id, @RequestBody CountIn body, Authentication a) {
        return service.setCount(id, body, a.getName(), admin(a));
    }

    @PostMapping("/{id}/cancel")
    public RequestOut cancel(@PathVariable Long id, Authentication a) {
        return service.cancelRequest(id, a.getName(), admin(a));
    }

    @PostMapping("/{id}/cancel-job")
    public RequestOut cancelJob(@PathVariable Long id, Authentication a) {
        return service.cancelJob(id, a.getName(), admin(a));
    }
}

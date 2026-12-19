package lk.aak.agency.controller.api;

import lk.aak.agency.creditbills.CreditBillDtos.*;
import lk.aak.agency.creditbills.CreditBillService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Credit-bill follow-up for the owner and the office. Roles are fixed in ApiSecurityConfig. Nothing here touches Connect Plus or the cash-flow figures. */
@RestController
@RequestMapping("/api/v1/credit-bills")
public class CreditBillApiController {

    private final CreditBillService service;

    public CreditBillApiController(CreditBillService service) {
        this.service = service;
    }

    @GetMapping
    public List<BillOut> list(@RequestParam(defaultValue = "open") String state, @RequestParam(required = false) String vehicle, @RequestParam(required = false) String q) {
        return service.list(state, vehicle, q);
    }

    @GetMapping("/summary")
    public Summary summary() {
        return service.summary();
    }

    @PostMapping("/{id}/payments")
    public BillOut pay(@PathVariable Long id, @RequestBody PaymentIn in, Authentication a) {
        return service.pay(id, in, a.getName());
    }

    @PostMapping("/payments/{paymentId}/reverse")
    public BillOut reverse(@PathVariable Long paymentId, @RequestBody ReverseIn in, Authentication a) {
        return service.reverse(paymentId, in, a.getName());
    }

    /** The owner confirmed this RD sales reading as credit in Connect Plus by hand: take its bills onto the list. */
    @PostMapping("/from-reading/{requestId}")
    public BackfillOut fromReading(@PathVariable Long requestId, @RequestBody ConfirmedIn in, Authentication a) {
        return service.captureFromReading(requestId, in != null && in.confirmedAsCredit(), a.getName());
    }

    @PostMapping("/backfill")
    public BackfillOut backfill(Authentication a) {
        return service.backfill(a.getName());
    }
}

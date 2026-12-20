package lk.aak.agency.controller.api;

import lk.aak.agency.cashsheets.CashSheetService;
import lk.aak.agency.cashsheets.CashSheetService.SheetOut;
import lk.aak.agency.util.BusinessTime;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/** The daily landscape cash sheets of the lorries (owner and office). Reads bills through the connector; never saves anything in Connect Plus. */
@RestController
@RequestMapping("/api/v1/cash-sheets")
public class CashSheetApiController {

    private final CashSheetService service;

    public CashSheetApiController(CashSheetService service) {
        this.service = service;
    }

    @GetMapping
    public SheetOut status(@RequestParam(required = false) LocalDate date, @RequestParam(required = false) LocalDate billDate) {
        LocalDate d = date == null ? BusinessTime.today() : date;
        return service.status(d, billDate == null ? CashSheetService.defaultBillDate(d) : billDate);
    }

    @PostMapping("/read")
    public SheetOut read(@RequestParam(required = false) LocalDate date, @RequestParam(required = false) LocalDate billDate,
                         @RequestParam(defaultValue = "false") boolean refresh, Authentication a) {
        LocalDate d = date == null ? BusinessTime.today() : date;
        boolean admin = a.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch("ROLE_ADMIN"::equals);
        return service.ask(d, billDate == null ? CashSheetService.defaultBillDate(d) : billDate, refresh, a.getName(), a.getName(), admin);
    }

    @GetMapping(value = "/pdf", produces = MediaType.APPLICATION_PDF_VALUE)
    public ResponseEntity<byte[]> pdf(@RequestParam(required = false) LocalDate date, @RequestParam(required = false) LocalDate billDate) {
        LocalDate d = date == null ? BusinessTime.today() : date;
        LocalDate b = billDate == null ? CashSheetService.defaultBillDate(d) : billDate;
        byte[] bytes = service.pdf(d, b);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename("AAK-Cash-Sheets-" + d + ".pdf").build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(bytes);
    }
}

package lk.aak.agency.controller.api;

import lk.aak.agency.today.TodayDtos.*;
import lk.aak.agency.today.TodayService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.time.LocalDate;

/** The Today page. ADMIN and OFFICE only (see ApiSecurityConfig). Refresh only queues read-only readings for the connector. */
@RestController
@RequestMapping("/api/v1/today")
public class TodayApiController {

    private final TodayService service;

    public TodayApiController(TodayService service) {
        this.service = service;
    }

    @GetMapping
    public TodayOut today(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return service.board(date);
    }

    @PostMapping("/refresh")
    public TodayOut refresh(@RequestBody(required = false) RefreshRequest body, Authentication a) {
        return service.refresh(body == null ? null : body.forDate(), a.getName());
    }
}

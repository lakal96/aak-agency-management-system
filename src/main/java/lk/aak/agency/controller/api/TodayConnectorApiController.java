package lk.aak.agency.controller.api;

import lk.aak.agency.today.TodayDtos.*;
import lk.aak.agency.today.TodayService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/** The connector takes its next read-only reading and reports it. Same secret token as the load connector: 404 when no token is set, 401 when it is wrong. */
@RestController
@RequestMapping("/api/v1/connector/read-tasks")
public class TodayConnectorApiController {

    private final TodayService service;
    private final String token;

    public TodayConnectorApiController(TodayService service, @Value("${app.connector.token:}") String token) {
        this.service = service;
        this.token = token == null ? "" : token.trim();
    }

    private HttpStatus refuse(String supplied) {
        if (token.length() < 24) return HttpStatus.NOT_FOUND;
        if (supplied == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), supplied.trim().getBytes(StandardCharsets.UTF_8))) return HttpStatus.UNAUTHORIZED;
        return null;
    }

    @PostMapping("/next")
    public ResponseEntity<ReadWork> next(@RequestHeader(value = "X-Connector-Token", required = false) String t) {
        HttpStatus no = refuse(t);
        if (no != null) return ResponseEntity.status(no).build();
        ReadWork w = service.next();
        return w == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(w);
    }

    @PostMapping("/{id}/done")
    public ResponseEntity<Void> done(@RequestHeader(value = "X-Connector-Token", required = false) String t, @PathVariable Long id, @RequestBody(required = false) ReadResult body) {
        HttpStatus no = refuse(t);
        if (no != null) return ResponseEntity.status(no).build();
        service.finish(id, true, body == null ? null : body.note());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/failed")
    public ResponseEntity<Void> failed(@RequestHeader(value = "X-Connector-Token", required = false) String t, @PathVariable Long id, @RequestBody(required = false) ReadResult body) {
        HttpStatus no = refuse(t);
        if (no != null) return ResponseEntity.status(no).build();
        service.finish(id, false, body == null ? null : body.note());
        return ResponseEntity.noContent().build();
    }
}

package lk.aak.agency.controller.api;

import lk.aak.agency.stocksnap.StockSnapDtos.*;
import lk.aak.agency.stocksnap.StockSnapService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/** The connector hands in readings of Connect Plus stock. Same secret token as the load connector: 404 when no token is set, 401 when it is wrong. */
@RestController
@RequestMapping("/api/v1/connector")
public class StockConnectorApiController {

    private final StockSnapService service;
    private final String token;

    public StockConnectorApiController(StockSnapService service, @Value("${app.connector.token:}") String token) {
        this.service = service;
        this.token = token == null ? "" : token.trim();
    }

    private HttpStatus refuse(String supplied) {
        if (token.length() < 24) return HttpStatus.NOT_FOUND;
        if (supplied == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), supplied.trim().getBytes(StandardCharsets.UTF_8))) return HttpStatus.UNAUTHORIZED;
        return null;
    }

    @PostMapping("/snapshots")
    public ResponseEntity<SnapshotOut> snapshot(@RequestHeader(value = "X-Connector-Token", required = false) String t, @RequestBody SnapshotIn body) {
        HttpStatus no = refuse(t);
        return no != null ? ResponseEntity.status(no).build() : ResponseEntity.ok(service.record(body));
    }

    @PostMapping("/day-flags")
    public ResponseEntity<Map<String, Integer>> dayFlags(@RequestHeader(value = "X-Connector-Token", required = false) String t, @RequestBody DayIn body) {
        HttpStatus no = refuse(t);
        return no != null ? ResponseEntity.status(no).build() : ResponseEntity.ok(Map.of("saved", service.recordDay(body)));
    }
}

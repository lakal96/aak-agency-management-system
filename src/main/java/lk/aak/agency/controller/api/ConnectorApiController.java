package lk.aak.agency.controller.api;

import lk.aak.agency.connector.LoadRequestDtos.*;
import lk.aak.agency.connector.LoadRequestService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;

/**
 * The connector (a small program next to Connect Plus) has no login. It proves itself with a long secret token, like the Gmail script:
 * without AAK_CONNECTOR_TOKEN on the server these addresses do not exist at all (404), a wrong token gets 401. It can hand in load requests it
 * read from the rep inbox, take the next piece of work a PERSON asked for, and report back. It cannot approve, prepare or press Save for anyone.
 */
@RestController
@RequestMapping("/api/v1/connector")
public class ConnectorApiController {

    private final LoadRequestService service;
    private final String token;

    public ConnectorApiController(LoadRequestService service, @Value("${app.connector.token:}") String token) {
        this.service = service;
        this.token = token == null ? "" : token.trim();
    }

    private HttpStatus refuse(String supplied) {
        if (token.length() < 24) return HttpStatus.NOT_FOUND;
        if (supplied == null || !MessageDigest.isEqual(token.getBytes(StandardCharsets.UTF_8), supplied.trim().getBytes(StandardCharsets.UTF_8))) return HttpStatus.UNAUTHORIZED;
        return null;
    }

    private <T> ResponseEntity<T> guarded(String supplied, java.util.function.Supplier<ResponseEntity<T>> work) {
        HttpStatus no = refuse(supplied);
        if (no != null) return ResponseEntity.status(no).build();
        return work.get();
    }

    @PostMapping("/load-requests/import")
    public ResponseEntity<ImportResult> importRequest(@RequestHeader(value = "X-Connector-Token", required = false) String t, @RequestBody ImportRequest body) {
        return guarded(t, () -> ResponseEntity.ok(service.importFromInbox(body)));
    }

    @PostMapping("/jobs/next")
    public ResponseEntity<Work> next(@RequestHeader(value = "X-Connector-Token", required = false) String t, @RequestBody(required = false) Beat beat) {
        return guarded(t, () -> {
            Optional<Work> work = service.next(beat == null ? null : beat.signedIn(), beat == null ? null : beat.note());
            return work.map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
        });
    }

    @PostMapping("/jobs/{id}/progress")
    public ResponseEntity<Void> progress(@RequestHeader(value = "X-Connector-Token", required = false) String t, @PathVariable Long id, @RequestBody Progress body) {
        return guarded(t, () -> { service.progress(id, body); return ResponseEntity.noContent().build(); });
    }

    @PostMapping("/jobs/{id}/prepared")
    public ResponseEntity<Void> prepared(@RequestHeader(value = "X-Connector-Token", required = false) String t, @PathVariable Long id, @RequestBody Prepared body) {
        return guarded(t, () -> { service.prepared(id, body); return ResponseEntity.noContent().build(); });
    }

    @PostMapping("/jobs/{id}/applied")
    public ResponseEntity<Void> applied(@RequestHeader(value = "X-Connector-Token", required = false) String t, @PathVariable Long id, @RequestBody Applied body) {
        return guarded(t, () -> { service.applied(id, body); return ResponseEntity.noContent().build(); });
    }

    @PostMapping("/heartbeat")
    public ResponseEntity<Void> heartbeat(@RequestHeader(value = "X-Connector-Token", required = false) String t, @RequestBody(required = false) Beat body) {
        return guarded(t, () -> { service.beat(body == null ? null : body.signedIn(), body == null ? null : body.note()); return ResponseEntity.noContent().build(); });
    }
}

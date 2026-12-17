package lk.aak.agency.connector;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/** The single row that says when the connector last called, and whether it is signed in to Connect Plus. */
@Entity
@Table(name = "connector_heartbeat")
public class ConnectorHeartbeat {

    @Id
    private Long id = 1L;

    @Column(name = "last_seen")
    private LocalDateTime lastSeen;

    @Column(name = "signed_in")
    private Boolean signedIn;

    @Column(length = 300)
    private String note;

    protected ConnectorHeartbeat() { }

    void beat(Boolean signedIn, String note, LocalDateTime at) {
        this.lastSeen = at;
        this.signedIn = signedIn;
        this.note = note == null ? null : note.substring(0, Math.min(300, note.length()));
    }

    public LocalDateTime getLastSeen() { return lastSeen; }
    public Boolean getSignedIn() { return signedIn; }
    public String getNote() { return note; }
}

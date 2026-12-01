package sealed.evidence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "custody_transfer")
public class CustodyTransfer {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "evidence_id")
    private Evidence evidence;

    @Column(nullable = false)
    private String fromHolder;

    @Column(nullable = false)
    private String toHolder;

    private String reason;

    @Column(nullable = false)
    private Instant occurredAt = Instant.now();

    protected CustodyTransfer() { }

    public CustodyTransfer(Evidence evidence, String fromHolder, String toHolder, String reason) {
        this.evidence = evidence;
        this.fromHolder = fromHolder;
        this.toHolder = toHolder;
        this.reason = reason;
    }

    public UUID getId() { return id; }
    public Evidence getEvidence() { return evidence; }
    public String getFromHolder() { return fromHolder; }
    public String getToHolder() { return toHolder; }
    public String getReason() { return reason; }
    public Instant getOccurredAt() { return occurredAt; }
}

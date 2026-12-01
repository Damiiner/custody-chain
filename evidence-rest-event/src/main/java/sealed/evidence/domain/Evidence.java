package sealed.evidence.domain;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "evidence")
public class Evidence {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(nullable = false)
    private String orderId;

    @Column(nullable = false, length = 1000)
    private String description;

    @Column(nullable = false, length = 64)
    private String declaredSha256;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private EvidenceStatus status = EvidenceStatus.PENDING;

    @Column(nullable = false)
    private String currentHolder;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    protected Evidence() { }

    public Evidence(String orderId, String description, String declaredSha256, String holder) {
        this.orderId = orderId;
        this.description = description;
        this.declaredSha256 = declaredSha256;
        this.currentHolder = holder;
    }

    public UUID getId() { return id; }
    public String getOrderId() { return orderId; }
    public String getDescription() { return description; }
    public String getDeclaredSha256() { return declaredSha256; }
    public EvidenceStatus getStatus() { return status; }
    public String getCurrentHolder() { return currentHolder; }
    public Instant getCreatedAt() { return createdAt; }

    public void setDescription(String description) { this.description = description; }
    public void setStatus(EvidenceStatus status) { this.status = status; }
    public void setCurrentHolder(String currentHolder) { this.currentHolder = currentHolder; }
}

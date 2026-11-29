package sealed.court.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

/** A seizure order issued by the (simulated) court. */
@Entity
@Table(name = "seizure_order")
public class SeizureOrderEntity {

    @Id
    @Column(name = "order_id", length = 64)
    private String orderId;

    @Column(nullable = false, length = 200)
    private String issuer;

    @Column(name = "case_number", nullable = false, length = 200)
    private String caseNumber;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    @Column(name = "valid_until", nullable = false)
    private LocalDate validUntil;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private OrderState status;

    @Column(name = "revocation_reason", length = 500)
    private String revocationReason;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected SeizureOrderEntity() {
    }

    public SeizureOrderEntity(String orderId, String issuer, String caseNumber,
                              LocalDate validFrom, LocalDate validUntil, Instant createdAt) {
        this.orderId = orderId;
        this.issuer = issuer;
        this.caseNumber = caseNumber;
        this.validFrom = validFrom;
        this.validUntil = validUntil;
        this.status = OrderState.ACTIVE;
        this.createdAt = createdAt;
    }

    /** True when the order covers the given day (bounds included). */
    public boolean coversDate(LocalDate day) {
        return !day.isBefore(validFrom) && !day.isAfter(validUntil);
    }

    public void revoke(String reason) {
        this.status = OrderState.REVOKED;
        this.revocationReason = reason;
    }

    public String getOrderId() { return orderId; }
    public String getIssuer() { return issuer; }
    public String getCaseNumber() { return caseNumber; }
    public LocalDate getValidFrom() { return validFrom; }
    public LocalDate getValidUntil() { return validUntil; }
    public OrderState getStatus() { return status; }
    public String getRevocationReason() { return revocationReason; }
    public Instant getCreatedAt() { return createdAt; }
}

package sealed.evidence.dto;

import java.time.Instant;
import java.util.UUID;
import sealed.evidence.domain.Evidence;
import sealed.evidence.domain.EvidenceStatus;

public record EvidenceResponse(UUID id, String orderId, String description, String declaredSha256,
                               EvidenceStatus status, String currentHolder, Instant createdAt) {
    public static EvidenceResponse from(Evidence e) {
        return new EvidenceResponse(e.getId(), e.getOrderId(), e.getDescription(), e.getDeclaredSha256(),
                e.getStatus(), e.getCurrentHolder(), e.getCreatedAt());
    }
}

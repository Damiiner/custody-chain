package sealed.evidence.dto;

import java.time.Instant;
import java.util.UUID;
import sealed.evidence.domain.CustodyTransfer;

public record TransferResponse(UUID id, UUID evidenceId, String fromHolder, String toHolder,
                               String reason, Instant occurredAt) {
    public static TransferResponse from(CustodyTransfer t) {
        return new TransferResponse(t.getId(), t.getEvidence().getId(), t.getFromHolder(),
                t.getToHolder(), t.getReason(), t.getOccurredAt());
    }
}

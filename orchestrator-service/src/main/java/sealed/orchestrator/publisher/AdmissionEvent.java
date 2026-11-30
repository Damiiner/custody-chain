package sealed.orchestrator.publisher;

import java.util.Map;
import java.util.UUID;

public record AdmissionEvent(
        UUID eventId,
        String type,
        UUID evidenceId,
        String occurredAt,
        Map<String, Object> payload
) {
}

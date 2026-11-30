package sealed.evidence.events;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/** Format commun de tous les événements (figé au kickoff). */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EventMessage(UUID eventId, String type, UUID evidenceId, Instant occurredAt,
                           Map<String, Object> payload) { }

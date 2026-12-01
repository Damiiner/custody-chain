package sealed.evidence.dto;

import jakarta.validation.constraints.Size;
import sealed.evidence.domain.EvidenceStatus;

/** PATCH : description et/ou status (seule la valeur REJECTED est acceptée). */
public record UpdateEvidenceRequest(@Size(min = 1, max = 1000) String description, EvidenceStatus status) { }

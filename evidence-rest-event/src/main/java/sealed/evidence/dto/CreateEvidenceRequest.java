package sealed.evidence.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record CreateEvidenceRequest(
        @NotBlank String orderId,
        @NotBlank @Size(max = 1000) String description,
        @NotBlank @Pattern(regexp = "^[0-9a-fA-F]{64}$", message = "must be a 64-character hex SHA-256")
        String declaredSha256) { }

package sealed.evidence.dto;

import jakarta.validation.constraints.NotBlank;

public record TransferRequest(@NotBlank String fromHolder, @NotBlank String toHolder, String reason) { }

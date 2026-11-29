package sealed.orchestrator.flow;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import sealed.orchestrator.client.EvidenceClient;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.util.UUID;

/** REST facade: the only way a web or mobile client starts an admission (through api-gateway). */
@RestController
@RequestMapping("/api/v1/admissions")
public class AdmissionController {

    private final AdmissionService service;
    private final ObjectMapper json;

    public AdmissionController(AdmissionService service, ObjectMapper json) {
        this.service = service;
        this.json = json;
    }

    public record AdmissionResponse(UUID evidenceId, String status, String sha256, long sizeBytes, String statusUrl) {
    }

    /**
     * Multipart: "metadata" (JSON: orderId, description, declaredSha256) and "file" (the disk image).
     * Answers 202 Accepted with Location: /api/v1/admissions/{evidenceId}; the item stays PENDING
     * until evidence-service consumes admission.completed.
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<AdmissionResponse> admit(
            @RequestHeader(value = "X-Investigator-Id", required = false) String investigatorId,
            @RequestPart("metadata") String metadataJson,
            @RequestPart("file") MultipartFile file) throws IOException {
        AdmissionMetadata metadata = parse(metadataJson);
        if (file.isEmpty()) {
            throw new InvalidMetadataException("The file part is empty");
        }
        AdmissionService.AdmissionAccepted accepted;
        try (InputStream in = file.getInputStream()) {
            accepted = service.admit(metadata, in, investigatorId);
        }
        String statusUrl = "/api/v1/admissions/" + accepted.evidenceId();
        return ResponseEntity.accepted()
                .location(URI.create(statusUrl))
                .body(new AdmissionResponse(accepted.evidenceId(), "PENDING", accepted.sha256(), accepted.sizeBytes(), statusUrl));
    }

    /** Status read from evidence-service: PENDING, then SEALED or REJECTED. */
    @GetMapping("/{evidenceId}")
    public EvidenceClient.EvidenceView status(@PathVariable UUID evidenceId) {
        return service.status(evidenceId);
    }

    private AdmissionMetadata parse(String metadataJson) {
        try {
            return json.readValue(metadataJson, AdmissionMetadata.class);
        } catch (JsonProcessingException e) {
            throw new InvalidMetadataException("metadata is not valid JSON: " + e.getOriginalMessage(), e);
        }
    }
}

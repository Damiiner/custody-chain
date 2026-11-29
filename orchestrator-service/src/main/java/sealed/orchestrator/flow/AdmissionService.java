package sealed.orchestrator.flow;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import sealed.integrity.v1.UploadResult;
import sealed.orchestrator.client.CourtClient;
import sealed.orchestrator.client.EvidenceClient;
import sealed.orchestrator.client.IntegrityClient;
import sealed.orchestrator.client.IntegrityFailureException;
import sealed.orchestrator.client.TransientIntegrityException;
import sealed.orchestrator.publisher.AdmissionEventPublisher;

import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Orchestration of one admission (section B2), a strict sequence with compensation:
 * 1 SOAP ValidateSeizureOrder -> 2 REST create PENDING -> 3 gRPC UploadChunks -> 4 gRPC VerifyHash
 * -> 5 AMQP admission.completed. Stateless: the status lives in evidence-service.
 */
@Service
public class AdmissionService {

    private static final Logger log = LoggerFactory.getLogger(AdmissionService.class);

    private final CourtClient courtClient;
    private final EvidenceClient evidenceClient;
    private final IntegrityClient integrityClient;
    private final AdmissionEventPublisher publisher;

    public AdmissionService(CourtClient courtClient, EvidenceClient evidenceClient,
                            IntegrityClient integrityClient, AdmissionEventPublisher publisher) {
        this.courtClient = courtClient;
        this.evidenceClient = evidenceClient;
        this.integrityClient = integrityClient;
        this.publisher = publisher;
    }

    public record AdmissionAccepted(UUID evidenceId, String sha256, long sizeBytes) {
    }

    public AdmissionAccepted admit(AdmissionMetadata metadata, InputStream file, String investigatorId) {
        if (investigatorId == null || investigatorId.isBlank()) {
            throw new InvalidMetadataException("X-Investigator-Id header is missing (it is set by api-gateway)");
        }
        if (!metadata.problems().isEmpty()) {
            throw new InvalidMetadataException(String.join("; ", metadata.problems()));
        }

        // 1. SOAP: 422 on a Fault (nothing created), 503 if the court is unreachable or the breaker is open.
        courtClient.validateSeizureOrder(metadata.orderId());

        // 2. REST: evidence PENDING, holder = investigator. On failure nothing to compensate (503).
        UUID evidenceId = evidenceClient.create(metadata.orderId(), metadata.description(),
                metadata.normalizedSha256(), investigatorId);
        log.info("Admission {}: evidence created PENDING for order {}", evidenceId, metadata.orderId());

        // 3. gRPC client streaming: the integrity-service discards a partial file itself.
        UploadResult upload;
        try {
            upload = integrityClient.upload(evidenceId.toString(), file);
        } catch (IntegrityFailureException e) {
            evidenceClient.reject(evidenceId);
            throw new ServiceUnavailableException("Upload not completed (" + e.getMessage() + "); evidence "
                    + evidenceId + " REJECTED", e);
        }

        // 4. gRPC unary: DATA_LOSS -> 422; UNAVAILABLE/DEADLINE_EXCEEDED after retries -> 503. Both reject.
        try {
            integrityClient.verifyHash(evidenceId.toString(), metadata.normalizedSha256());
        } catch (HashMismatchException e) {
            evidenceClient.reject(evidenceId);
            throw new HashMismatchException("Computed SHA-256 " + upload.getSha256() + " differs from declared "
                    + metadata.normalizedSha256() + "; evidence " + evidenceId + " REJECTED, file deleted", e);
        } catch (TransientIntegrityException | IntegrityFailureException e) {
            evidenceClient.reject(evidenceId);
            throw new ServiceUnavailableException("Hash verification not completed (" + e.getMessage()
                    + "); evidence " + evidenceId + " REJECTED", e);
        }

        // 5. AMQP with broker confirm: on failure 503, evidence stays PENDING.
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("orderId", metadata.orderId());
        payload.put("investigatorId", investigatorId);
        payload.put("sha256", upload.getSha256());
        payload.put("sizeBytes", upload.getSizeBytes());
        payload.put("description", metadata.description());
        publisher.publishAdmissionCompleted(evidenceId, payload);

        log.info("Admission {} accepted: {} bytes, sha256={}", evidenceId, upload.getSizeBytes(), upload.getSha256());
        return new AdmissionAccepted(evidenceId, upload.getSha256(), upload.getSizeBytes());
    }

    public EvidenceClient.EvidenceView status(UUID evidenceId) {
        return evidenceClient.get(evidenceId);
    }
}

package sealed.orchestrator.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import sealed.orchestrator.flow.AdmissionNotFoundException;
import sealed.orchestrator.flow.InvalidMetadataException;
import sealed.orchestrator.flow.ServiceUnavailableException;

import java.util.Map;
import java.util.UUID;

/**
 * REST client of evidence-service (P1), section B5 call 2.
 * POST is not idempotent: never retried. PATCH REJECTED is idempotent: 2 attempts.
 */
@Component
public class EvidenceClient {

    private static final Logger log = LoggerFactory.getLogger(EvidenceClient.class);
    private static final String INVESTIGATOR_HEADER = "X-Investigator-Id";

    private final RestClient evidenceRestClient;

    public EvidenceClient(RestClient evidenceRestClient) {
        this.evidenceRestClient = evidenceRestClient;
    }

    public record EvidenceView(UUID id, String orderId, String description, String declaredSha256,
                               String status, String currentHolder, String createdAt, String updatedAt) {
    }

    public UUID create(String orderId, String description, String declaredSha256, String investigatorId) {
        try {
            EvidenceView created = evidenceRestClient.post()
                    .uri("/api/v1/evidence")
                    .header(INVESTIGATOR_HEADER, investigatorId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("orderId", orderId, "description", description, "declaredSha256", declaredSha256))
                    .retrieve()
                    .body(EvidenceView.class);
            if (created == null || created.id() == null) {
                throw new ServiceUnavailableException("evidence-service returned an empty body");
            }
            return created.id();
        } catch (HttpClientErrorException.BadRequest e) {
            throw new InvalidMetadataException("evidence-service refused the metadata: " + e.getResponseBodyAsString(), e);
        } catch (RestClientException e) {
            throw new ServiceUnavailableException("evidence-service unavailable, admission stopped: " + e.getMessage(), e);
        }
    }

    /** Compensation: PATCH status REJECTED, 2 attempts. Returns false if both failed (logged). */
    public boolean reject(UUID evidenceId) {
        for (int attempt = 1; attempt <= 2; attempt++) {
            try {
                evidenceRestClient.patch()
                        .uri("/api/v1/evidence/{id}", evidenceId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(Map.of("status", "REJECTED"))
                        .retrieve()
                        .toBodilessEntity();
                log.info("Evidence {} set to REJECTED", evidenceId);
                return true;
            } catch (RestClientException e) {
                log.warn("PATCH REJECTED attempt {}/2 for {} failed: {}", attempt, evidenceId, e.getMessage());
            }
        }
        log.error("Evidence {} could not be set to REJECTED; it stays PENDING and can be deleted", evidenceId);
        return false;
    }

    public EvidenceView get(UUID evidenceId) {
        try {
            return evidenceRestClient.get()
                    .uri("/api/v1/evidence/{id}", evidenceId)
                    .retrieve()
                    .body(EvidenceView.class);
        } catch (HttpClientErrorException.NotFound e) {
            throw new AdmissionNotFoundException("No admission for evidence " + evidenceId, e);
        } catch (RestClientException e) {
            throw new ServiceUnavailableException("evidence-service unavailable: " + e.getMessage(), e);
        }
    }
}

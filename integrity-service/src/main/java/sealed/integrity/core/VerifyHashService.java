package sealed.integrity.core;

import io.grpc.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sealed.integrity.hashing.ChunkedSha256;
import sealed.integrity.streaming.AuditLog;
import sealed.integrity.streaming.EvidenceStorage;
import sealed.integrity.v1.VerifyHashRequest;
import sealed.integrity.v1.VerifyHashResponse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * VerifyHash business logic (P3).
 *
 * The hash recorded during UploadChunks is compared with the hash declared by the investigator, so the
 * file is never read again. Outcomes (contract integrity.proto):
 * <ul>
 *   <li>INVALID_ARGUMENT: bad evidence id or declared hash;</li>
 *   <li>NOT_FOUND: nothing was uploaded for this id, or the file was already deleted after a mismatch;</li>
 *   <li>match: a VERIFIED record is written and match=true is returned;</li>
 *   <li>mismatch: the stored file is deleted, a MISMATCH record is written, then DATA_LOSS;</li>
 *   <li>UNAVAILABLE: the volume cannot be read or written (the orchestrator may retry).</li>
 * </ul>
 */
public class VerifyHashService {

    private static final Logger log = LoggerFactory.getLogger(VerifyHashService.class);
    /** Same rule as EvidenceStorage: the id is used in a file name, so only letters, digits and '-'. */
    private static final Pattern VALID_ID = Pattern.compile("^[A-Za-z0-9-]{1,64}$");

    private final EvidenceStorage storage;
    private final AuditLog auditLog;

    public VerifyHashService(EvidenceStorage storage, AuditLog auditLog) {
        this.storage = storage;
        this.auditLog = auditLog;
    }

    public VerifyHashResponse verify(VerifyHashRequest request) {
        String evidenceId = request.getEvidenceId();
        String declared;
        try {
            if (!VALID_ID.matcher(evidenceId).matches()) {
                throw new IllegalArgumentException("invalid evidence id");
            }
            declared = ChunkedSha256.normalize(request.getDeclaredSha256());
        } catch (IllegalArgumentException e) {
            throw Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException();
        }

        try {
            Optional<String> recorded = auditLog.recordedSha256(evidenceId);
            if (recorded.isEmpty() || !storage.exists(evidenceId)) {
                throw Status.NOT_FOUND
                        .withDescription("no stored file for evidence " + evidenceId)
                        .asRuntimeException();
            }
            String recordedSha256 = recorded.get();

            if (ChunkedSha256.sameHash(recordedSha256, declared)) {
                auditLog.append(evidenceId, AuditLog.Kind.VERIFIED, recordedSha256);
                log.info("VerifyHash {}: match", evidenceId);
                return VerifyHashResponse.newBuilder()
                        .setEvidenceId(evidenceId)
                        .setMatch(true)
                        .setRecordedSha256(recordedSha256)
                        .build();
            }

            // Compensation inside integrity-service: the file that does not match is not kept.
            storage.delete(evidenceId);
            auditLog.append(evidenceId, AuditLog.Kind.MISMATCH, declared);
            log.warn("VerifyHash {}: MISMATCH (recorded {}, declared {}), stored file deleted",
                    evidenceId, recordedSha256, declared);
            throw Status.DATA_LOSS
                    .withDescription("hash mismatch for evidence " + evidenceId
                            + ": recorded " + recordedSha256 + ", declared " + declared)
                    .asRuntimeException();
        } catch (IOException | UncheckedIOException e) {
            log.error("VerifyHash {}: storage error", evidenceId, e);
            throw GrpcErrors.toException(e);
        }
    }
}

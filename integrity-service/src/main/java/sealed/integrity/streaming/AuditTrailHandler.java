package sealed.integrity.streaming;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.util.List;
import com.google.protobuf.Timestamp;
import java.time.Instant;
import sealed.integrity.v1.AuditKind;
import sealed.integrity.v1.AuditRecord;
import sealed.integrity.v1.ListAuditTrailRequest;

/**
 * Server side of the server-streaming RPC ListAuditTrail: one onNext per audit record, oldest first,
 * then onCompleted.
 *
 * P3's gRPC service calls it from listAuditTrail():
 * <pre>
 *   auditTrailHandler.handle(request, response);
 * </pre>
 */
public class AuditTrailHandler {

    private final AuditLog audit;

    public AuditTrailHandler(AuditLog audit) {
        this.audit = audit;
    }

    public void handle(ListAuditTrailRequest request, StreamObserver<AuditRecord> response) {
        List<AuditLog.Entry> entries;
        try {
            EvidenceStorage.requireValidId(request.getEvidenceId());
            entries = audit.list(request.getEvidenceId());
        } catch (IllegalArgumentException e) {
            response.onError(Status.INVALID_ARGUMENT.withDescription(e.getMessage()).asRuntimeException());
            return;
        } catch (IOException | RuntimeException e) {
            response.onError(Status.INTERNAL.withDescription("audit log unreadable").asRuntimeException());
            return;
        }
        if (entries.isEmpty()) {
            response.onError(Status.NOT_FOUND.withDescription("no audit records for this evidence").asRuntimeException());
            return;
        }
        for (AuditLog.Entry entry : entries) {
            response.onNext(toProto(entry));
        }
        response.onCompleted();
    }

    private static AuditRecord toProto(AuditLog.Entry entry) {
        return AuditRecord.newBuilder()
                .setEvidenceId(entry.evidenceId())
                .setKind(toProto(entry.kind()))
                .setSha256(entry.sha256())
                .setRecordedAt(toProto(entry.recordedAt()))
                .build();
    }

    private static Timestamp toProto(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }

    private static AuditKind toProto(AuditLog.Kind kind) {
        return switch (kind) {
            case UPLOADED -> AuditKind.UPLOADED;
            case VERIFIED -> AuditKind.VERIFIED;
            case MISMATCH -> AuditKind.MISMATCH;
        };
    }
}

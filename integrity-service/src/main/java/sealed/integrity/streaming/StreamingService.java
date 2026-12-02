package sealed.integrity.streaming;

import com.google.protobuf.Timestamp;
import io.grpc.Status;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sealed.integrity.core.GrpcErrors;
import sealed.integrity.core.StreamingRpcs;
import sealed.integrity.v1.AuditKind;
import sealed.integrity.v1.AuditRecord;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.ListAuditTrailRequest;
import sealed.integrity.v1.UploadResult;

/**
 * The two streaming RPCs of integrity-service (P4), plugged into P3's IntegrityGrpcService.
 *
 * UploadChunks (client streaming): onNext writes a chunk, onCompleted publishes the file and records
 * UPLOADED, onError or any failure discards the partial file.
 * ListAuditTrail (server streaming): one onNext per audit record, oldest first, then onCompleted.
 */
@Component
public class StreamingService implements StreamingRpcs {

    private static final Logger log = LoggerFactory.getLogger(StreamingService.class);

    private final EvidenceStorage storage;
    private final AuditLog auditLog;

    public StreamingService(EvidenceStorage storage, AuditLog auditLog) {
        this.storage = storage;
        this.auditLog = auditLog;
    }

    @Override
    public StreamObserver<Chunk> uploadChunks(StreamObserver<UploadResult> responseObserver) {
        return new UploadObserver(responseObserver);
    }

    @Override
    public void listAuditTrail(ListAuditTrailRequest request, StreamObserver<AuditRecord> responseObserver) {
        String evidenceId = request.getEvidenceId();
        try {
            EvidenceStorage.requireValidId(evidenceId);
            List<AuditLog.Entry> entries = auditLog.list(evidenceId);
            if (entries.isEmpty()) {
                throw Status.NOT_FOUND
                        .withDescription("no audit records for evidence " + evidenceId)
                        .asRuntimeException();
            }
            for (AuditLog.Entry entry : entries) {
                if (responseObserver instanceof ServerCallStreamObserver<AuditRecord> call && call.isCancelled()) {
                    return; // the client left, stop sending
                }
                responseObserver.onNext(toProto(entry));
            }
            responseObserver.onCompleted();
        } catch (IOException | RuntimeException e) {
            responseObserver.onError(GrpcErrors.toException(e));
        }
    }

    private static AuditRecord toProto(AuditLog.Entry entry) {
        Instant at = entry.recordedAt();
        return AuditRecord.newBuilder()
                .setEvidenceId(entry.evidenceId())
                .setKind(AuditKind.valueOf(entry.kind().name()))
                .setSha256(entry.sha256())
                .setRecordedAt(Timestamp.newBuilder().setSeconds(at.getEpochSecond()).setNanos(at.getNano()))
                .build();
    }

    /** One running upload. gRPC calls its methods one at a time, so no locking is needed. */
    private final class UploadObserver implements StreamObserver<Chunk> {

        private final StreamObserver<UploadResult> response;
        private String evidenceId;
        private EvidenceStorage.Upload upload;
        private boolean finished;

        UploadObserver(StreamObserver<UploadResult> response) {
            this.response = response;
        }

        @Override
        public void onNext(Chunk chunk) {
            if (finished) {
                return;
            }
            try {
                if (upload == null) {
                    upload = storage.begin(chunk.getEvidenceId());
                    evidenceId = chunk.getEvidenceId();
                } else if (!evidenceId.equals(chunk.getEvidenceId())) {
                    throw new IllegalArgumentException("evidence id changed during the upload");
                }
                upload.write(chunk.getOffset(), chunk.getData().toByteArray());
            } catch (IOException | RuntimeException e) {
                fail(e);
            }
        }

        /** The client cancelled, its deadline expired or the connection broke: discard the partial file. */
        @Override
        public void onError(Throwable error) {
            if (finished) {
                return;
            }
            log.warn("UploadChunks {} interrupted: {}", evidenceId, error.toString());
            finished = true;
            discard();
        }

        @Override
        public void onCompleted() {
            if (finished) {
                return;
            }
            if (upload == null) {
                fail(Status.INVALID_ARGUMENT.withDescription("no chunk received").asRuntimeException());
                return;
            }
            EvidenceStorage.StoredFile stored;
            try {
                stored = upload.commit();
            } catch (IOException | RuntimeException e) {
                fail(e);
                return;
            }
            try {
                auditLog.append(evidenceId, AuditLog.Kind.UPLOADED, stored.sha256());
            } catch (IOException | RuntimeException e) {
                // Without an audit record VerifyHash could not find this file, so the file is not kept.
                deleteStoredFile();
                fail(e);
                return;
            }
            finished = true;
            log.info("UploadChunks {}: stored {} bytes", evidenceId, stored.sizeBytes());
            response.onNext(UploadResult.newBuilder()
                    .setEvidenceId(evidenceId)
                    .setSha256(stored.sha256())
                    .setSizeBytes(stored.sizeBytes())
                    .build());
            response.onCompleted();
        }

        private void fail(Throwable error) {
            finished = true;
            discard();
            response.onError(GrpcErrors.toException(error));
        }

        private void discard() {
            if (upload != null) {
                upload.close(); // abort(): deletes the partial file, does nothing after a commit
            }
        }

        private void deleteStoredFile() {
            try {
                storage.delete(evidenceId);
            } catch (IOException e) {
                log.error("could not delete {} after an audit failure", evidenceId, e);
            }
        }
    }
}
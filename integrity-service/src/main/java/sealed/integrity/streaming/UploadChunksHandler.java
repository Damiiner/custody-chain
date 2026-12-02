package sealed.integrity.streaming;

import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.UploadResult;

/**
 * Server side of the client-streaming RPC UploadChunks. One instance serves one upload.
 *
 * P3's gRPC service returns it from uploadChunks():
 * <pre>
 *   public StreamObserver&lt;Chunk&gt; uploadChunks(StreamObserver&lt;UploadResult&gt; response) {
 *       return new UploadChunksHandler(storage, auditLog, response);
 *   }
 * </pre>
 *
 * onNext: write the chunk (the SHA-256 is computed while chunks arrive, nothing is held in memory).
 * onCompleted: publish the file, record UPLOADED, answer with the hash and the size.
 * onError: the client cancelled or the connection broke, so the partial file is deleted and nothing is recorded.
 * Any validation or storage failure ends the call with a gRPC status and deletes the partial file.
 */
public class UploadChunksHandler implements StreamObserver<Chunk> {

    private static final Logger log = LoggerFactory.getLogger(UploadChunksHandler.class);

    private final EvidenceStorage storage;
    private final AuditLog audit;
    private final StreamObserver<UploadResult> response;

    private String evidenceId;
    private EvidenceStorage.Upload upload;
    private boolean finished;

    public UploadChunksHandler(EvidenceStorage storage, AuditLog audit, StreamObserver<UploadResult> response) {
        this.storage = storage;
        this.audit = audit;
        this.response = response;
    }

    @Override
    public void onNext(Chunk chunk) {
        if (finished) {
            return;
        }
        try {
            if (upload == null) {
                evidenceId = chunk.getEvidenceId();
                upload = storage.begin(evidenceId);
            } else if (!evidenceId.equals(chunk.getEvidenceId())) {
                throw new IllegalArgumentException("evidence id changed during the upload");
            }
            upload.write(chunk.getOffset(), chunk.getData().toByteArray());
        } catch (Exception e) {
            fail(e);
        }
    }

    @Override
    public void onError(Throwable t) {
        if (finished) {
            return;
        }
        finished = true;
        discard();
        log.warn("upload cancelled by the client: {}", Status.fromThrowable(t).getCode());
    }

    @Override
    public void onCompleted() {
        if (finished) {
            return;
        }
        if (upload == null) {
            fail(new IllegalArgumentException("empty upload"));
            return;
        }
        EvidenceStorage.StoredFile stored;
        try {
            stored = upload.commit();
        } catch (Exception e) {
            fail(e);
            return;
        }
        try {
            audit.append(evidenceId, AuditLog.Kind.UPLOADED, stored.sha256());
        } catch (Exception e) {
            // no file without an audit record: undo the publication
            try {
                storage.delete(evidenceId);
            } catch (IOException ignored) {
                // best effort
            }
            fail(e);
            return;
        }
        finished = true;
        response.onNext(UploadResult.newBuilder()
                .setEvidenceId(evidenceId)
                .setSha256(stored.sha256())
                .setSizeBytes(stored.sizeBytes())
                .build());
        response.onCompleted();
    }

    private void fail(Exception e) {
        finished = true;
        discard();
        Status status = toStatus(e);
        log.warn("upload refused: {}", status.getCode());
        response.onError(status.asRuntimeException());
    }

    private void discard() {
        if (upload != null) {
            upload.abort();
        }
    }

    static Status toStatus(Exception e) {
        if (e instanceof FileAlreadyExistsException) {
            return Status.ALREADY_EXISTS.withDescription("evidence already stored or being uploaded");
        }
        if (e instanceof IllegalArgumentException) {
            return Status.INVALID_ARGUMENT.withDescription(e.getMessage());
        }
        return Status.INTERNAL.withDescription("storage error");
    }
}

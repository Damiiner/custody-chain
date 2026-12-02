package sealed.integrity.core;

import io.grpc.stub.StreamObserver;
import sealed.integrity.v1.AuditRecord;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.ListAuditTrailRequest;
import sealed.integrity.v1.UploadResult;

/**
 * Hand-off between the core (P3) and the streaming package (P4).
 *
 * grpc-java needs a single class per service, so {@link IntegrityGrpcService} owns the service and
 * delegates the two streaming RPCs to the bean that implements this interface (sealed.integrity.streaming).
 * While no such bean exists, both RPCs answer UNIMPLEMENTED.
 */
public interface StreamingRpcs {

    /** Client streaming: returns the observer that receives the chunks. */
    StreamObserver<Chunk> uploadChunks(StreamObserver<UploadResult> responseObserver);

    /** Server streaming: sends every audit record of the evidence item, oldest first. */
    void listAuditTrail(ListAuditTrailRequest request, StreamObserver<AuditRecord> responseObserver);
}

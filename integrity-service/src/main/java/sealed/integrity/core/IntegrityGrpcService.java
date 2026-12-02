package sealed.integrity.core;

import io.grpc.Context;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import sealed.integrity.v1.AuditRecord;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.IntegrityServiceGrpc;
import sealed.integrity.v1.ListAuditTrailRequest;
import sealed.integrity.v1.UploadResult;
import sealed.integrity.v1.VerifyHashRequest;
import sealed.integrity.v1.VerifyHashResponse;

/**
 * The gRPC service sealed.integrity.v1.IntegrityService.
 *
 * VerifyHash is implemented here (core, P3). UploadChunks and ListAuditTrail are delegated to the
 * {@link StreamingRpcs} bean of the streaming package (P4); without it they answer UNIMPLEMENTED.
 */
public class IntegrityGrpcService extends IntegrityServiceGrpc.IntegrityServiceImplBase {

    private final VerifyHashService verifyHashService;
    private final StreamingRpcs streaming;

    /** @param streaming the streaming implementation, or null while it does not exist */
    public IntegrityGrpcService(VerifyHashService verifyHashService, StreamingRpcs streaming) {
        this.verifyHashService = verifyHashService;
        this.streaming = streaming;
    }

    @Override
    public void verifyHash(VerifyHashRequest request, StreamObserver<VerifyHashResponse> responseObserver) {
        Status cancelled = GrpcErrors.cancelledCall(Context.current());
        if (cancelled != null) {
            responseObserver.onError(cancelled.asRuntimeException());
            return;
        }
        VerifyHashResponse response;
        try {
            response = verifyHashService.verify(request);
        } catch (RuntimeException e) {
            responseObserver.onError(GrpcErrors.toException(e));
            return;
        }
        responseObserver.onNext(response);
        responseObserver.onCompleted();
    }

    @Override
    public StreamObserver<Chunk> uploadChunks(StreamObserver<UploadResult> responseObserver) {
        if (streaming == null) {
            return super.uploadChunks(responseObserver);
        }
        return streaming.uploadChunks(responseObserver);
    }

    @Override
    public void listAuditTrail(ListAuditTrailRequest request, StreamObserver<AuditRecord> responseObserver) {
        if (streaming == null) {
            super.listAuditTrail(request, responseObserver);
            return;
        }
        streaming.listAuditTrail(request, responseObserver);
    }
}

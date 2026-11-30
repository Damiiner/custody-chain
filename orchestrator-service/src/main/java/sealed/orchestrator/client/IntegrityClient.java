package sealed.orchestrator.client;

import com.google.protobuf.ByteString;
import io.github.resilience4j.retry.annotation.Retry;
import io.grpc.ManagedChannel;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCallStreamObserver;
import io.grpc.stub.ClientResponseObserver;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.IntegrityServiceGrpc;
import sealed.integrity.v1.UploadResult;
import sealed.integrity.v1.VerifyHashRequest;
import sealed.integrity.v1.VerifyHashResponse;
import sealed.orchestrator.flow.HashMismatchException;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * gRPC client of integrity-service (P1). Section B5 calls 3 and 4:
 * UploadChunks: async stub, deadline 60 s, no retry (the request body is consumed while streaming);
 * VerifyHash: blocking stub, deadline 2 s. UNAVAILABLE and DEADLINE_EXCEEDED are thrown as TransientIntegrityException,
 * so that P5 can retry them (3 attempts, 200 ms, 400 ms) without touching the flow.
 */
@Component
public class IntegrityClient {

    public static final int CHUNK_SIZE = 64 * 1024;
    static final long UPLOAD_DEADLINE_SECONDS = 60;
    static final long VERIFY_DEADLINE_SECONDS = 2;
    private static final Logger log = LoggerFactory.getLogger(IntegrityClient.class);

    private final ManagedChannel integrityChannel;

    public IntegrityClient(ManagedChannel integrityChannel) {
        this.integrityChannel = integrityChannel;
    }

    /**
     * Streams the file in 64 KB chunks. Respects gRPC flow control (isReady), so at most a few chunks
     * are buffered: the file is never held in memory.
     */
    public UploadResult upload(String evidenceId, InputStream file) {
        CompletableFuture<UploadResult> result = new CompletableFuture<>();
        Object readyLock = new Object();

        ClientResponseObserver<Chunk, UploadResult> responseObserver = new ClientResponseObserver<>() {
            @Override
            public void beforeStart(ClientCallStreamObserver<Chunk> requestStream) {
                requestStream.setOnReadyHandler(() -> {
                    synchronized (readyLock) {
                        readyLock.notifyAll();
                    }
                });
            }

            @Override
            public void onNext(UploadResult value) {
                result.complete(value);
            }

            @Override
            public void onError(Throwable t) {
                result.completeExceptionally(t);
                synchronized (readyLock) {
                    readyLock.notifyAll();
                }
            }

            @Override
            public void onCompleted() {
                // the result arrived in onNext
            }
        };

        ClientCallStreamObserver<Chunk> requests = (ClientCallStreamObserver<Chunk>) IntegrityServiceGrpc
                .newStub(integrityChannel)
                .withDeadlineAfter(UPLOAD_DEADLINE_SECONDS, TimeUnit.SECONDS)
                .uploadChunks(responseObserver);
        try {
            byte[] buffer = new byte[CHUNK_SIZE];
            long offset = 0;
            int read;
            while ((read = file.readNBytes(buffer, 0, CHUNK_SIZE)) > 0) {
                synchronized (readyLock) {
                    while (!requests.isReady() && !result.isDone()) {
                        readyLock.wait(100);
                    }
                }
                if (result.isDone()) {
                    break; // the server failed early; its status is read below
                }
                requests.onNext(Chunk.newBuilder()
                        .setEvidenceId(evidenceId)
                        .setOffset(offset)
                        .setData(ByteString.copyFrom(buffer, 0, read))
                        .build());
                offset += read;
            }
            if (!result.isDone()) {
                requests.onCompleted();
            }
            UploadResult uploaded = result.get(UPLOAD_DEADLINE_SECONDS + 5, TimeUnit.SECONDS);
            log.info("Uploaded evidence {}: {} bytes, sha256={}", evidenceId, uploaded.getSizeBytes(), uploaded.getSha256());
            return uploaded;
        } catch (IOException e) {
            requests.onError(Status.CANCELLED.withDescription("request body unreadable").asRuntimeException());
            throw new IntegrityFailureException("Could not read the uploaded file: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            requests.onError(Status.CANCELLED.asRuntimeException());
            throw new IntegrityFailureException("Upload interrupted", e);
        } catch (ExecutionException e) {
            Status status = Status.fromThrowable(e.getCause());
            throw new IntegrityFailureException("UploadChunks failed: " + status.getCode() + " " + status.getDescription(), e.getCause());
        } catch (TimeoutException e) {
            requests.onError(Status.DEADLINE_EXCEEDED.asRuntimeException());
            throw new IntegrityFailureException("UploadChunks timed out", e);
        }
    }

    @Retry(name = "verifyHash")
    public VerifyHashResponse verifyHash(String evidenceId, String declaredSha256) {
        try {
            return IntegrityServiceGrpc.newBlockingStub(integrityChannel)
                    .withDeadlineAfter(VERIFY_DEADLINE_SECONDS, TimeUnit.SECONDS)
                    .verifyHash(VerifyHashRequest.newBuilder()
                            .setEvidenceId(evidenceId)
                            .setDeclaredSha256(declaredSha256)
                            .build());
        } catch (StatusRuntimeException e) {
            Status.Code code = e.getStatus().getCode();
            switch (code) {
                case DATA_LOSS -> throw new HashMismatchException(e.getStatus().getDescription(), e);
                case UNAVAILABLE, DEADLINE_EXCEEDED ->
                        throw new TransientIntegrityException("VerifyHash " + code + ": " + e.getStatus().getDescription(), e);
                default -> throw new IntegrityFailureException("VerifyHash " + code + ": " + e.getStatus().getDescription(), e);
            }
        }
    }
}

package sealed.integrity.streaming;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.ByteString;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.protobuf.services.ProtoReflectionService;
import io.grpc.reflection.v1alpha.ServerReflectionGrpc;
import io.grpc.reflection.v1alpha.ServerReflectionRequest;
import io.grpc.reflection.v1alpha.ServerReflectionResponse;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sealed.integrity.v1.AuditKind;
import sealed.integrity.v1.AuditRecord;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.IntegrityServiceGrpc;
import sealed.integrity.v1.ListAuditTrailRequest;
import sealed.integrity.v1.UploadResult;

/**
 * Integration test of the two streaming RPCs over a real gRPC call, in memory (no network port).
 * The service class here only delegates to the two handlers, like P3's service will.
 */
class GrpcStreamingTest {

    private static final String ID = "ev-0001";

    @TempDir
    Path dir;

    private Server server;
    private ManagedChannel channel;
    private EvidenceStorage storage;
    private AuditLog audit;
    private IntegrityServiceGrpc.IntegrityServiceStub stub;

    @BeforeEach
    void start() throws IOException {
        storage = new EvidenceStorage(dir.resolve("files"), 10L * 1024 * 1024);
        audit = new AuditLog(dir.resolve("audit").resolve("audit.log"));
        AuditTrailHandler trail = new AuditTrailHandler(audit);

        IntegrityServiceGrpc.IntegrityServiceImplBase service = new IntegrityServiceGrpc.IntegrityServiceImplBase() {
            @Override
            public StreamObserver<Chunk> uploadChunks(StreamObserver<UploadResult> response) {
                return new UploadChunksHandler(storage, audit, response);
            }

            @Override
            public void listAuditTrail(ListAuditTrailRequest request, StreamObserver<AuditRecord> response) {
                trail.handle(request, response);
            }
        };

        String name = "integrity-test-" + System.nanoTime();
        server = InProcessServerBuilder.forName(name).directExecutor()
                .addService(service)
                .addService(ProtoReflectionService.newInstance())
                .build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        stub = IntegrityServiceGrpc.newStub(channel);
    }

    @AfterEach
    void stop() throws InterruptedException {
        channel.shutdownNow();
        server.shutdownNow();
        channel.awaitTermination(5, TimeUnit.SECONDS);
        server.awaitTermination(5, TimeUnit.SECONDS);
    }

    // ---- helpers ----

    private static final class UploadOutcome implements StreamObserver<UploadResult> {
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<UploadResult> result = new AtomicReference<>();
        final AtomicReference<Throwable> error = new AtomicReference<>();

        @Override public void onNext(UploadResult value) { result.set(value); }
        @Override public void onError(Throwable t) { error.set(t); done.countDown(); }
        @Override public void onCompleted() { done.countDown(); }

        Status.Code code() {
            return Status.fromThrowable(error.get()).getCode();
        }
    }

    private static Chunk chunk(String id, long offset, byte[] data, int from, int len) {
        return Chunk.newBuilder().setEvidenceId(id).setOffset(offset)
                .setData(ByteString.copyFrom(data, from, len)).build();
    }

    private static String sha256(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static byte[] randomBytes(int size) {
        byte[] data = new byte[size];
        new Random(42).nextBytes(data);
        return data;
    }

    private UploadOutcome upload(String id, byte[] data, int chunkSize) throws Exception {
        UploadOutcome outcome = new UploadOutcome();
        StreamObserver<Chunk> request = stub.uploadChunks(outcome);
        for (int offset = 0; offset < data.length; offset += chunkSize) {
            int len = Math.min(chunkSize, data.length - offset);
            request.onNext(chunk(id, offset, data, offset, len));
        }
        request.onCompleted();
        assertThat(outcome.done.await(5, TimeUnit.SECONDS)).isTrue();
        return outcome;
    }

    private List<AuditRecord> trail(String id, AtomicReference<Throwable> error) throws InterruptedException {
        List<AuditRecord> records = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        stub.listAuditTrail(ListAuditTrailRequest.newBuilder().setEvidenceId(id).build(), new StreamObserver<>() {
            @Override public void onNext(AuditRecord value) { records.add(value); }
            @Override public void onError(Throwable t) { error.set(t); done.countDown(); }
            @Override public void onCompleted() { done.countDown(); }
        });
        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        return records;
    }

    private long partFiles() throws IOException {
        try (Stream<Path> files = Files.list(dir.resolve("files"))) {
            return files.filter(p -> p.getFileName().toString().endsWith(".part")).count();
        }
    }

    // ---- UploadChunks ----

    @Test
    void uploadOfSeveralChunksReturnsTheHashAndTheSize() throws Exception {
        byte[] data = randomBytes(1_000_000);

        UploadOutcome outcome = upload(ID, data, 64 * 1024);

        assertThat(outcome.error.get()).isNull();
        assertThat(outcome.result.get().getEvidenceId()).isEqualTo(ID);
        assertThat(outcome.result.get().getSizeBytes()).isEqualTo(data.length);
        assertThat(outcome.result.get().getSha256()).isEqualTo(sha256(data));
        assertThat(Files.readAllBytes(dir.resolve("files").resolve(ID))).isEqualTo(data);
        assertThat(partFiles()).isZero();
    }

    @Test
    void uploadIsRecordedInTheAuditTrail() throws Exception {
        byte[] data = randomBytes(10_000);
        upload(ID, data, 4096);

        AtomicReference<Throwable> error = new AtomicReference<>();
        List<AuditRecord> records = trail(ID, error);

        assertThat(error.get()).isNull();
        assertThat(records).hasSize(1);
        assertThat(records.get(0).getKind()).isEqualTo(AuditKind.UPLOADED);
        assertThat(records.get(0).getSha256()).isEqualTo(sha256(data));
        assertThat(records.get(0).getRecordedAt().getSeconds()).isPositive();
    }

    @Test
    void clientCancelDiscardsThePartialFileAndRecordsNothing() throws Exception {
        byte[] data = randomBytes(20_000);
        UploadOutcome outcome = new UploadOutcome();
        StreamObserver<Chunk> request = stub.uploadChunks(outcome);
        request.onNext(chunk(ID, 0, data, 0, 10_000));
        assertThat(partFiles()).isEqualTo(1);

        request.onError(new RuntimeException("client gave up"));

        assertThat(outcome.done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(partFiles()).isZero();
        assertThat(storage.exists(ID)).isFalse();
        assertThat(audit.list(ID)).isEmpty();
    }

    @Test
    void aWrongOffsetIsRejectedAndNothingIsKept() throws Exception {
        byte[] data = randomBytes(2_000);
        UploadOutcome outcome = new UploadOutcome();
        StreamObserver<Chunk> request = stub.uploadChunks(outcome);
        request.onNext(chunk(ID, 0, data, 0, 1_000));
        request.onNext(chunk(ID, 5_000, data, 1_000, 1_000));

        assertThat(outcome.done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(outcome.code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(partFiles()).isZero();
        assertThat(storage.exists(ID)).isFalse();
        assertThat(audit.list(ID)).isEmpty();
    }

    @Test
    void anIdWithPathTraversalIsRejected() throws Exception {
        UploadOutcome outcome = upload("../../etc/passwd", randomBytes(100), 100);

        assertThat(outcome.code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(dir.resolve("files")).isEmptyDirectory();
    }

    @Test
    void uploadingTheSameEvidenceTwiceIsRefused() throws Exception {
        byte[] data = randomBytes(5_000);
        upload(ID, data, 1_000);

        UploadOutcome second = upload(ID, randomBytes(5_000), 1_000);

        assertThat(second.code()).isEqualTo(Status.Code.ALREADY_EXISTS);
        assertThat(Files.readAllBytes(dir.resolve("files").resolve(ID))).isEqualTo(data);
        assertThat(audit.list(ID)).hasSize(1);
    }

    @Test
    void anEmptyUploadIsRefused() throws Exception {
        UploadOutcome outcome = new UploadOutcome();
        StreamObserver<Chunk> request = stub.uploadChunks(outcome);
        request.onCompleted();

        assertThat(outcome.done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(outcome.code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void changingTheIdInTheMiddleOfAnUploadIsRefused() throws Exception {
        byte[] data = randomBytes(2_000);
        UploadOutcome outcome = new UploadOutcome();
        StreamObserver<Chunk> request = stub.uploadChunks(outcome);
        request.onNext(chunk(ID, 0, data, 0, 1_000));
        request.onNext(chunk("ev-other", 1_000, data, 1_000, 1_000));

        assertThat(outcome.done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(outcome.code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(partFiles()).isZero();
        assertThat(storage.exists("ev-other")).isFalse();
    }

    @Test
    void aFileOverTheLimitIsRefused() throws Exception {
        UploadOutcome outcome = upload(ID, randomBytes(11 * 1024 * 1024), 256 * 1024);

        assertThat(outcome.code()).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(partFiles()).isZero();
        assertThat(storage.exists(ID)).isFalse();
    }

    // ---- ListAuditTrail ----

    @Test
    void auditTrailIsStreamedOldestFirst() throws Exception {
        upload(ID, randomBytes(3_000), 1_000);
        String sha = audit.recordedSha256(ID).orElseThrow();
        audit.append(ID, AuditLog.Kind.VERIFIED, sha);
        audit.append(ID, AuditLog.Kind.MISMATCH, sha);

        AtomicReference<Throwable> error = new AtomicReference<>();
        List<AuditRecord> records = trail(ID, error);

        assertThat(error.get()).isNull();
        assertThat(records).extracting(AuditRecord::getKind)
                .containsExactly(AuditKind.UPLOADED, AuditKind.VERIFIED, AuditKind.MISMATCH);
    }

    @Test
    void auditTrailOfAnUnknownEvidenceIsNotFound() throws Exception {
        AtomicReference<Throwable> error = new AtomicReference<>();
        List<AuditRecord> records = trail("ev-unknown", error);

        assertThat(records).isEmpty();
        assertThat(Status.fromThrowable(error.get()).getCode()).isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void auditTrailWithAnInvalidIdIsRejected() throws Exception {
        AtomicReference<Throwable> error = new AtomicReference<>();
        trail("../x", error);

        assertThat(error.get()).isInstanceOf(StatusRuntimeException.class);
        assertThat(Status.fromThrowable(error.get()).getCode()).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    // ---- reflection ----

    @Test
    void reflectionListsTheIntegrityService() throws Exception {
        List<String> services = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        StreamObserver<ServerReflectionRequest> request = ServerReflectionGrpc.newStub(channel)
                .serverReflectionInfo(new StreamObserver<ServerReflectionResponse>() {
                    @Override public void onNext(ServerReflectionResponse r) {
                        r.getListServicesResponse().getServiceList().forEach(s -> services.add(s.getName()));
                    }
                    @Override public void onError(Throwable t) { done.countDown(); }
                    @Override public void onCompleted() { done.countDown(); }
                });
        request.onNext(ServerReflectionRequest.newBuilder().setListServices("").build());
        request.onCompleted();

        assertThat(done.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(services).contains("sealed.integrity.v1.IntegrityService");
    }
}

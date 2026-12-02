package sealed.integrity.streaming;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.protobuf.ByteString;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.reflection.v1alpha.ServerReflectionGrpc;
import io.grpc.reflection.v1alpha.ServerReflectionRequest;
import io.grpc.reflection.v1alpha.ServerReflectionResponse;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sealed.integrity.core.GrpcServerRunner;
import sealed.integrity.core.IntegrityGrpcService;
import sealed.integrity.core.VerifyHashService;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.IntegrityServiceGrpc;
import sealed.integrity.v1.ListAuditTrailRequest;
import sealed.integrity.v1.UploadResult;

/**
 * Edge cases of the streaming RPCs that StreamingIntegrationTest does not cover, and server reflection
 * on the real GrpcServerRunner (the one Compose starts on port 9090).
 */
class StreamingEdgeCasesTest {

    /** Small limit so that a file over the limit needs only a few bytes. */
    private static final long MAX_FILE_BYTES = 100;

    @TempDir
    Path dir;

    private Path files;
    private IntegrityGrpcService service;
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws IOException {
        files = dir.resolve("files");
        EvidenceStorage storage = new EvidenceStorage(files, MAX_FILE_BYTES);
        AuditLog auditLog = new AuditLog(dir.resolve("audit").resolve("audit.log"));
        service = new IntegrityGrpcService(new VerifyHashService(storage, auditLog),
                new StreamingService(storage, auditLog));
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).addService(service).build().start();
        channel = InProcessChannelBuilder.forName(name).build();
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    private static Chunk chunk(String id, long offset, int size) {
        return Chunk.newBuilder().setEvidenceId(id).setOffset(offset)
                .setData(ByteString.copyFrom(new byte[size])).build();
    }

    private long fileCount() throws IOException {
        try (Stream<Path> list = Files.list(files)) {
            return list.count();
        }
    }

    /** Sends the chunks and returns the status code the upload ended with (OK if it succeeded). */
    private Status.Code upload(List<Chunk> chunks) throws Exception {
        CompletableFuture<Throwable> outcome = new CompletableFuture<>();
        StreamObserver<Chunk> requests = IntegrityServiceGrpc.newStub(channel)
                .withDeadlineAfter(10, TimeUnit.SECONDS)
                .uploadChunks(new StreamObserver<UploadResult>() {
                    @Override
                    public void onNext(UploadResult value) {
                    }

                    @Override
                    public void onError(Throwable t) {
                        outcome.complete(t);
                    }

                    @Override
                    public void onCompleted() {
                        outcome.complete(null);
                    }
                });
        for (Chunk c : chunks) {
            requests.onNext(c);
        }
        requests.onCompleted();
        Throwable error = outcome.get(10, TimeUnit.SECONDS);
        return error == null ? Status.Code.OK : Status.fromThrowable(error).getCode();
    }

    @Test
    void changingTheEvidenceIdInTheMiddleOfAnUploadIsInvalidArgumentAndLeavesNoFile() throws Exception {
        Status.Code code = upload(List.of(chunk("ev-aaaa", 0, 10), chunk("ev-bbbb", 10, 10)));

        assertEquals(Status.Code.INVALID_ARGUMENT, code);
        assertEquals(0, fileCount());
    }

    @Test
    void aFileOverTheSizeLimitIsInvalidArgumentAndLeavesNoFile() throws Exception {
        // three chunks of 60 bytes: the second one goes over the 100-byte limit
        Status.Code code = upload(List.of(chunk("ev-big", 0, 60), chunk("ev-big", 60, 60), chunk("ev-big", 120, 60)));

        assertEquals(Status.Code.INVALID_ARGUMENT, code);
        assertEquals(0, fileCount());
    }

    @Test
    void aFileExactlyAtTheLimitIsAccepted() throws Exception {
        Status.Code code = upload(List.of(chunk("ev-exact", 0, 60), chunk("ev-exact", 60, 40)));

        assertEquals(Status.Code.OK, code);
        assertEquals(1, fileCount());
    }

    @Test
    void auditTrailWithAnInvalidIdIsInvalidArgument() {
        StatusRuntimeException error = assertThrows(StatusRuntimeException.class, () ->
                IntegrityServiceGrpc.newBlockingStub(channel)
                        .withDeadlineAfter(10, TimeUnit.SECONDS)
                        .listAuditTrail(ListAuditTrailRequest.newBuilder().setEvidenceId("../secret").build())
                        .forEachRemaining(record -> { }));

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
    }

    @Test
    void realServerExposesReflectionSoGrpcurlCanListTheServices() throws Exception {
        EvidenceStorage storage = new EvidenceStorage(dir.resolve("reflection-files"), MAX_FILE_BYTES);
        AuditLog auditLog = new AuditLog(dir.resolve("reflection-audit").resolve("audit.log"));
        GrpcServerRunner runner = new GrpcServerRunner(0, new IntegrityGrpcService(
                new VerifyHashService(storage, auditLog), new StreamingService(storage, auditLog)));
        runner.start();
        ManagedChannel real = ManagedChannelBuilder.forAddress("localhost", runner.getPort()).usePlaintext().build();
        try {
            List<String> services = new CopyOnWriteArrayList<>();
            CompletableFuture<Void> done = new CompletableFuture<>();
            StreamObserver<ServerReflectionRequest> requests = ServerReflectionGrpc.newStub(real)
                    .withDeadlineAfter(10, TimeUnit.SECONDS)
                    .serverReflectionInfo(new StreamObserver<ServerReflectionResponse>() {
                        @Override
                        public void onNext(ServerReflectionResponse response) {
                            response.getListServicesResponse().getServiceList()
                                    .forEach(s -> services.add(s.getName()));
                        }

                        @Override
                        public void onError(Throwable t) {
                            done.completeExceptionally(t);
                        }

                        @Override
                        public void onCompleted() {
                            done.complete(null);
                        }
                    });
            requests.onNext(ServerReflectionRequest.newBuilder().setListServices("").build());
            requests.onCompleted();
            done.get(10, TimeUnit.SECONDS);

            assertNotNull(services);
            assertTrue(services.contains("sealed.integrity.v1.IntegrityService"), "services: " + services);
            assertTrue(services.contains("grpc.health.v1.Health"), "services: " + services);
        } finally {
            real.shutdownNow();
            runner.stop();
        }
    }
}

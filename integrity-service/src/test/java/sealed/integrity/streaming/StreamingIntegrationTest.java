package sealed.integrity.streaming;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import com.google.protobuf.ByteString;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sealed.integrity.core.IntegrityGrpcService;
import sealed.integrity.core.VerifyHashService;
import sealed.integrity.v1.AuditKind;
import sealed.integrity.v1.AuditRecord;
import sealed.integrity.v1.Chunk;
import sealed.integrity.v1.IntegrityServiceGrpc;
import sealed.integrity.v1.ListAuditTrailRequest;
import sealed.integrity.v1.UploadResult;
import sealed.integrity.v1.VerifyHashRequest;
import sealed.integrity.v1.VerifyHashResponse;

/** Real gRPC calls over an in-process channel: client streaming, server streaming and VerifyHash together. */
class StreamingIntegrationTest {

    private static final String SHA_OF_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    @TempDir
    Path dir;

    private Path files;
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void startServer() throws IOException {
        files = dir.resolve("files");
        EvidenceStorage storage = new EvidenceStorage(files, 1024 * 1024);
        AuditLog auditLog = new AuditLog(dir.resolve("audit").resolve("audit.log"));
        IntegrityGrpcService service = new IntegrityGrpcService(
                new VerifyHashService(storage, auditLog),
                new StreamingService(storage, auditLog));
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).addService(service).build().start();
        channel = InProcessChannelBuilder.forName(name).build();
    }

    @AfterEach
    void stopServer() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    // ---------- helpers ----------

    private static Chunk chunk(String id, long offset, byte[] data) {
        return Chunk.newBuilder().setEvidenceId(id).setOffset(offset).setData(ByteString.copyFrom(data)).build();
    }

    private UploadResult upload(List<Chunk> chunks) throws Exception {
        CompletableFuture<UploadResult> result = new CompletableFuture<>();
        StreamObserver<Chunk> requests = IntegrityServiceGrpc.newStub(channel)
                .withDeadlineAfter(10, TimeUnit.SECONDS)
                .uploadChunks(new StreamObserver<UploadResult>() {
                    @Override
                    public void onNext(UploadResult value) {
                        result.complete(value);
                    }

                    @Override
                    public void onError(Throwable t) {
                        result.completeExceptionally(t);
                    }

                    @Override
                    public void onCompleted() {
                    }
                });
        for (Chunk c : chunks) {
            requests.onNext(c);
        }
        requests.onCompleted();
        try {
            return result.get(10, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            throw (StatusRuntimeException) e.getCause();
        }
    }

    private UploadResult uploadText(String id, String text) throws Exception {
        return upload(List.of(chunk(id, 0, text.getBytes(StandardCharsets.UTF_8))));
    }

    private VerifyHashResponse verify(String id, String declaredSha256) {
        return IntegrityServiceGrpc.newBlockingStub(channel)
                .withDeadlineAfter(10, TimeUnit.SECONDS)
                .verifyHash(VerifyHashRequest.newBuilder()
                        .setEvidenceId(id).setDeclaredSha256(declaredSha256).build());
    }

    private List<AuditRecord> auditTrail(String id) {
        Iterator<AuditRecord> records = IntegrityServiceGrpc.newBlockingStub(channel)
                .withDeadlineAfter(10, TimeUnit.SECONDS)
                .listAuditTrail(ListAuditTrailRequest.newBuilder().setEvidenceId(id).build());
        List<AuditRecord> all = new ArrayList<>();
        records.forEachRemaining(all::add);
        return all;
    }

    private static List<AuditKind> kinds(List<AuditRecord> records) {
        return records.stream().map(AuditRecord::getKind).toList();
    }

    private long fileCount() throws IOException {
        try (Stream<Path> list = Files.list(files)) {
            return list.count();
        }
    }

    private void waitForFileCount(long expected) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (fileCount() != expected) {
            if (System.nanoTime() > deadline) {
                fail("expected " + expected + " files but found " + fileCount());
            }
            Thread.sleep(20);
        }
    }

    // ---------- UploadChunks ----------

    @Test
    void uploadStoresTheFileAndReturnsSha256AndSize() throws Exception {
        byte[] data = new byte[200_000];
        new Random(42).nextBytes(data);
        List<Chunk> chunks = new ArrayList<>();
        for (int off = 0; off < data.length; off += 65536) {
            int len = Math.min(65536, data.length - off);
            chunks.add(chunk("ev-big", off, Arrays.copyOfRange(data, off, off + len)));
        }

        UploadResult result = upload(chunks);

        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        assertEquals("ev-big", result.getEvidenceId());
        assertEquals(expected, result.getSha256());
        assertEquals(data.length, result.getSizeBytes());
        assertArrayEquals(data, Files.readAllBytes(files.resolve("ev-big")));
        assertEquals(1, fileCount()); // no .part file left
    }

    @Test
    void wrongOffsetIsInvalidArgumentAndLeavesNoFile() throws Exception {
        StatusRuntimeException error = assertThrows(StatusRuntimeException.class, () -> upload(List.of(
                chunk("ev-offset", 0, new byte[] {1, 2}),
                chunk("ev-offset", 5, new byte[] {3}))));

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        assertEquals(0, fileCount());
    }

    @Test
    void secondUploadOfTheSameEvidenceIsAlreadyExists() throws Exception {
        uploadText("ev-twice", "abc");

        StatusRuntimeException error = assertThrows(StatusRuntimeException.class,
                () -> uploadText("ev-twice", "different"));

        assertEquals(Status.Code.ALREADY_EXISTS, error.getStatus().getCode());
        assertEquals("abc", Files.readString(files.resolve("ev-twice")));
    }

    @Test
    void cancelledUploadLeavesNoFile() throws Exception {
        StreamObserver<Chunk> requests = IntegrityServiceGrpc.newStub(channel)
                .withDeadlineAfter(10, TimeUnit.SECONDS)
                .uploadChunks(new StreamObserver<UploadResult>() {
                    @Override
                    public void onNext(UploadResult value) {
                    }

                    @Override
                    public void onError(Throwable t) {
                    }

                    @Override
                    public void onCompleted() {
                    }
                });
        requests.onNext(chunk("ev-cancel", 0, new byte[] {1, 2, 3}));
        waitForFileCount(1); // the server has started writing ev-cancel.part
        requests.onError(new RuntimeException("client gives up"));
        waitForFileCount(0); // the partial file was discarded
    }

    @Test
    void pathTraversalIdIsInvalidArgument() throws Exception {
        StatusRuntimeException error = assertThrows(StatusRuntimeException.class,
                () -> upload(List.of(chunk("../evil", 0, new byte[] {1}))));

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        assertFalse(Files.exists(dir.resolve("evil")));
        assertEquals(0, fileCount());
    }

    @Test
    void emptyStreamIsInvalidArgument() {
        StatusRuntimeException error = assertThrows(StatusRuntimeException.class, () -> upload(List.of()));

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
    }

    // ---------- VerifyHash together with the streaming part ----------

    @Test
    void verifyHashMatchesAfterUpload() throws Exception {
        uploadText("ev-ok", "abc");

        VerifyHashResponse response = verify("ev-ok", SHA_OF_ABC);

        assertTrue(response.getMatch());
        assertEquals(SHA_OF_ABC, response.getRecordedSha256());
    }

    @Test
    void verifyHashMismatchIsDataLossDeletesTheFileAndIsAudited() throws Exception {
        uploadText("ev-bad", "abc");

        StatusRuntimeException error = assertThrows(StatusRuntimeException.class,
                () -> verify("ev-bad", "0".repeat(64)));

        assertEquals(Status.Code.DATA_LOSS, error.getStatus().getCode());
        assertFalse(Files.exists(files.resolve("ev-bad")));
        assertEquals(List.of(AuditKind.UPLOADED, AuditKind.MISMATCH), kinds(auditTrail("ev-bad")));
    }

    // ---------- ListAuditTrail ----------

    @Test
    void auditTrailIsStreamedOldestFirst() throws Exception {
        uploadText("ev-trail", "abc");
        verify("ev-trail", SHA_OF_ABC);

        List<AuditRecord> records = auditTrail("ev-trail");

        assertEquals(List.of(AuditKind.UPLOADED, AuditKind.VERIFIED), kinds(records));
        assertEquals(SHA_OF_ABC, records.get(0).getSha256());
        assertTrue(records.get(0).getRecordedAt().getSeconds() > 0);
    }

    @Test
    void auditTrailOfAnUnknownEvidenceIsNotFound() {
        StatusRuntimeException error = assertThrows(StatusRuntimeException.class, () -> auditTrail("nobody"));

        assertEquals(Status.Code.NOT_FOUND, error.getStatus().getCode());
    }
}
package sealed.integrity.core;

import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sealed.integrity.hashing.ChunkedSha256;
import sealed.integrity.streaming.AuditLog;
import sealed.integrity.streaming.EvidenceStorage;
import sealed.integrity.v1.AuditRecord;
import sealed.integrity.v1.IntegrityServiceGrpc;
import sealed.integrity.v1.ListAuditTrailRequest;
import sealed.integrity.v1.VerifyHashRequest;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** The gRPC adapter: status codes on the wire, delegation of the streaming RPCs. */
class IntegrityGrpcServiceTest {

    private static final String ID = "evidence-1";
    private static final String SHA = ChunkedSha256.of("image");

    @TempDir
    Path dir;

    private EvidenceStorage storage;
    private AuditLog auditLog;
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void setUp() throws IOException {
        storage = new EvidenceStorage(dir.resolve("files"), 1024);
        auditLog = new AuditLog(dir.resolve("audit.tsv"));
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    private IntegrityServiceGrpc.IntegrityServiceBlockingStub start(StreamingRpcs streaming) throws IOException {
        String name = InProcessServerBuilder.generateName();
        server = InProcessServerBuilder.forName(name).directExecutor()
                .addService(new IntegrityGrpcService(new VerifyHashService(storage, auditLog), streaming))
                .build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
        return IntegrityServiceGrpc.newBlockingStub(channel).withDeadlineAfter(2, TimeUnit.SECONDS);
    }

    private void uploaded() throws IOException {
        try (EvidenceStorage.Upload upload = storage.begin(ID)) {
            upload.write(0, "image".getBytes());
            auditLog.append(ID, AuditLog.Kind.UPLOADED, upload.commit().sha256());
        }
    }

    private static Status.Code code(Runnable call) {
        return catchThrowableOfType(call::run, StatusRuntimeException.class).getStatus().getCode();
    }

    private static VerifyHashRequest request(String declared) {
        return VerifyHashRequest.newBuilder().setEvidenceId(ID).setDeclaredSha256(declared).build();
    }

    @Test
    void verifyHashAnswersMatchOverTheWire() throws IOException {
        var stub = start(null);
        uploaded();
        assertThat(stub.verifyHash(request(SHA)).getMatch()).isTrue();
    }

    @Test
    void statusCodesReachTheClient() throws IOException {
        var stub = start(null);
        assertThat(code(() -> stub.verifyHash(request(SHA)))).isEqualTo(Status.Code.NOT_FOUND);
        assertThat(code(() -> stub.verifyHash(request("bad")))).isEqualTo(Status.Code.INVALID_ARGUMENT);
        uploaded();
        assertThat(code(() -> stub.verifyHash(request(ChunkedSha256.of("other"))))).isEqualTo(Status.Code.DATA_LOSS);
    }

    @Test
    void expiredDeadlineIsDeadlineExceeded() throws IOException {
        var stub = start(null);
        uploaded();
        assertThat(code(() -> stub.withDeadlineAfter(-1, TimeUnit.SECONDS).verifyHash(request(SHA))))
                .isEqualTo(Status.Code.DEADLINE_EXCEEDED);
    }

    @Test
    void streamingRpcsAreUnimplementedWithoutTheStreamingPackage() throws IOException {
        var stub = start(null);
        assertThat(code(() -> stub.listAuditTrail(ListAuditTrailRequest.newBuilder().setEvidenceId(ID).build()).hasNext()))
                .isEqualTo(Status.Code.UNIMPLEMENTED);
    }

    @Test
    void streamingRpcsAreDelegated() throws IOException {
        StreamingRpcs streaming = mock(StreamingRpcs.class);
        doAnswer(invocation -> {
            StreamObserver<AuditRecord> observer = invocation.getArgument(1);
            observer.onNext(AuditRecord.newBuilder().setEvidenceId(ID).build());
            observer.onCompleted();
            return null;
        }).when(streaming).listAuditTrail(any(), any());
        var stub = start(streaming);

        Iterator<AuditRecord> records = stub.listAuditTrail(ListAuditTrailRequest.newBuilder().setEvidenceId(ID).build());
        assertThat(records.next().getEvidenceId()).isEqualTo(ID);
        assertThat(records.hasNext()).isFalse();
    }
}

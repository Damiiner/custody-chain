package sealed.integrity.core;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sealed.integrity.hashing.ChunkedSha256;
import sealed.integrity.streaming.AuditLog;
import sealed.integrity.streaming.EvidenceStorage;
import sealed.integrity.v1.VerifyHashRequest;
import sealed.integrity.v1.VerifyHashResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class VerifyHashServiceTest {

    private static final String ID = "3f1c2d9e-0b7a-4c55-9a51-6c7d2b0e8f11";
    private static final byte[] CONTENT = "laptop disk image".getBytes(StandardCharsets.UTF_8);
    private static final String SHA = ChunkedSha256.of(CONTENT);
    private static final String OTHER_SHA = ChunkedSha256.of("something else");

    @TempDir
    Path dir;

    private EvidenceStorage storage;
    private AuditLog auditLog;
    private VerifyHashService service;

    @BeforeEach
    void setUp() throws IOException {
        storage = new EvidenceStorage(dir.resolve("files"), 1024 * 1024);
        auditLog = new AuditLog(dir.resolve("audit/audit-trail.tsv"));
        service = new VerifyHashService(storage, auditLog);
    }

    /** What UploadChunks leaves behind: the stored file and an UPLOADED record. */
    private void uploaded(String id, byte[] content) throws IOException {
        try (EvidenceStorage.Upload upload = storage.begin(id)) {
            upload.write(0, content);
            EvidenceStorage.StoredFile stored = upload.commit();
            auditLog.append(id, AuditLog.Kind.UPLOADED, stored.sha256());
        }
    }

    private static VerifyHashRequest request(String id, String declared) {
        return VerifyHashRequest.newBuilder().setEvidenceId(id).setDeclaredSha256(declared).build();
    }

    private static Status.Code codeOf(Runnable call) {
        return catchThrowableOfType(call::run, StatusRuntimeException.class).getStatus().getCode();
    }

    @Test
    void matchingHashIsVerifiedAndRecorded() throws IOException {
        uploaded(ID, CONTENT);

        VerifyHashResponse response = service.verify(request(ID, SHA));

        assertThat(response.getMatch()).isTrue();
        assertThat(response.getRecordedSha256()).isEqualTo(SHA);
        assertThat(response.getEvidenceId()).isEqualTo(ID);
        assertThat(storage.exists(ID)).isTrue();
        assertThat(auditLog.list(ID)).extracting(AuditLog.Entry::kind)
                .containsExactly(AuditLog.Kind.UPLOADED, AuditLog.Kind.VERIFIED);
    }

    @Test
    void declaredHashInUpperCaseStillMatches() throws IOException {
        uploaded(ID, CONTENT);
        assertThat(service.verify(request(ID, SHA.toUpperCase())).getMatch()).isTrue();
    }

    @Test
    void mismatchDeletesTheFileRecordsItAndAnswersDataLoss() throws IOException {
        uploaded(ID, CONTENT);

        StatusRuntimeException error = catchThrowableOfType(
                () -> service.verify(request(ID, OTHER_SHA)), StatusRuntimeException.class);

        assertThat(error.getStatus().getCode()).isEqualTo(Status.Code.DATA_LOSS);
        assertThat(error.getStatus().getDescription()).contains(SHA).contains(OTHER_SHA);
        assertThat(storage.exists(ID)).isFalse();
        assertThat(auditLog.list(ID)).extracting(AuditLog.Entry::kind)
                .containsExactly(AuditLog.Kind.UPLOADED, AuditLog.Kind.MISMATCH);
        assertThat(auditLog.list(ID).get(1).sha256()).isEqualTo(OTHER_SHA);
    }

    @Test
    void afterAMismatchTheEvidenceIsGone() throws IOException {
        uploaded(ID, CONTENT);
        codeOf(() -> service.verify(request(ID, OTHER_SHA)));

        assertThat(codeOf(() -> service.verify(request(ID, SHA)))).isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void unknownEvidenceIsNotFound() {
        assertThat(codeOf(() -> service.verify(request(ID, SHA)))).isEqualTo(Status.Code.NOT_FOUND);
    }

    @Test
    void invalidInputIsInvalidArgument() {
        assertThat(codeOf(() -> service.verify(request("", SHA)))).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(codeOf(() -> service.verify(request("../etc/passwd", SHA)))).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(codeOf(() -> service.verify(request(ID, "")))).isEqualTo(Status.Code.INVALID_ARGUMENT);
        assertThat(codeOf(() -> service.verify(request(ID, "1234")))).isEqualTo(Status.Code.INVALID_ARGUMENT);
    }

    @Test
    void storageFailureIsUnavailable() throws IOException {
        AuditLog brokenLog = mock(AuditLog.class);
        when(brokenLog.recordedSha256(anyString())).thenThrow(new IOException("disk error"));
        VerifyHashService withBrokenLog = new VerifyHashService(storage, brokenLog);

        assertThatThrownBy(() -> withBrokenLog.verify(request(ID, SHA)))
                .isInstanceOfSatisfying(StatusRuntimeException.class,
                        e -> assertThat(e.getStatus().getCode()).isEqualTo(Status.Code.UNAVAILABLE));
    }
}

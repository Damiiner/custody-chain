package sealed.integrity.streaming;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sealed.integrity.streaming.AuditLog;

class AuditLogTest {

    private static final String HASH_A = "a".repeat(64);
    private static final String HASH_B = "b".repeat(64);

    @TempDir
    Path dir;

    private Path file;
    private AuditLog log;

    @BeforeEach
    void setUp() throws IOException {
        file = dir.resolve("audit").resolve("audit.log");
        log = new AuditLog(file, Clock.fixed(Instant.parse("2026-12-01T20:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void recordsAreListedOldestFirst() throws Exception {
        log.append("ev-1", AuditLog.Kind.UPLOADED, HASH_A);
        log.append("ev-1", AuditLog.Kind.VERIFIED, HASH_A);

        List<AuditLog.Entry> entries = log.list("ev-1");

        assertEquals(2, entries.size());
        assertEquals(AuditLog.Kind.UPLOADED, entries.get(0).kind());
        assertEquals(AuditLog.Kind.VERIFIED, entries.get(1).kind());
        assertEquals(Instant.parse("2026-12-01T20:00:00Z"), entries.get(0).recordedAt());
    }

    @Test
    void listOnlyReturnsTheRequestedEvidence() throws Exception {
        log.append("ev-1", AuditLog.Kind.UPLOADED, HASH_A);
        log.append("ev-2", AuditLog.Kind.UPLOADED, HASH_B);

        assertEquals(1, log.list("ev-2").size());
        assertTrue(log.list("ev-3").isEmpty());
    }

    @Test
    void recordedSha256IsTheLatestUploadedHash() throws Exception {
        log.append("ev-1", AuditLog.Kind.UPLOADED, HASH_A);
        log.append("ev-1", AuditLog.Kind.UPLOADED, HASH_B);
        log.append("ev-1", AuditLog.Kind.MISMATCH, HASH_B);

        assertEquals(HASH_B, log.recordedSha256("ev-1").orElseThrow());
        assertTrue(log.recordedSha256("unknown").isEmpty());
    }

    @Test
    void mismatchRecordsCanHaveNoHash() throws Exception {
        log.append("ev-1", AuditLog.Kind.MISMATCH, null);
        assertEquals("", log.list("ev-1").get(0).sha256());
    }

    @Test
    void rejectsValuesThatCouldInjectLogLines() {
        assertThrows(IllegalArgumentException.class,
                () -> log.append("ev-1\tUPLOADED", AuditLog.Kind.UPLOADED, HASH_A));
        assertThrows(IllegalArgumentException.class,
                () -> log.append("ev-1", AuditLog.Kind.UPLOADED, "abc\nev-2\tVERIFIED\t" + HASH_A));
        assertThrows(IllegalArgumentException.class,
                () -> log.append("ev-1", AuditLog.Kind.UPLOADED, "not-a-hash"));
    }

    @Test
    void recordsSurviveARestart() throws Exception {
        log.append("ev-1", AuditLog.Kind.UPLOADED, HASH_A);

        AuditLog reopened = new AuditLog(file);

        assertEquals(1, reopened.list("ev-1").size());
    }
}
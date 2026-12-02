package sealed.integrity.streaming;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import sealed.integrity.streaming.EvidenceStorage;

class EvidenceStorageTest {

    @TempDir
    Path dir;

    private Path files;
    private EvidenceStorage storage;

    @BeforeEach
    void setUp() throws IOException {
        files = dir.resolve("files");
        storage = new EvidenceStorage(files, 1024 * 1024);
    }

    private long fileCount() throws IOException {
        try (Stream<Path> list = Files.list(files)) {
            return list.count();
        }
    }

    @Test
    void storesChunksAndReturnsSha256AndSize() throws Exception {
        try (EvidenceStorage.Upload upload = storage.begin("ev-1")) {
            upload.write(0, "ab".getBytes(StandardCharsets.UTF_8));
            upload.write(2, "c".getBytes(StandardCharsets.UTF_8));
            EvidenceStorage.StoredFile stored = upload.commit();
            // SHA-256 of "abc", a well-known test vector
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", stored.sha256());
            assertEquals(3, stored.sizeBytes());
        }
        assertEquals("abc", Files.readString(files.resolve("ev-1")));
        assertFalse(Files.exists(files.resolve("ev-1.part")));
    }

    @Test
    void chunkedHashEqualsTheHashOfTheWholeFile() throws Exception {
        byte[] data = new byte[200_000];
        new Random(42).nextBytes(data);
        EvidenceStorage.StoredFile stored;
        try (EvidenceStorage.Upload upload = storage.begin("big")) {
            for (int off = 0; off < data.length; off += 65536) {
                int len = Math.min(65536, data.length - off);
                upload.write(off, Arrays.copyOfRange(data, off, off + len));
            }
            stored = upload.commit();
        }
        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        assertEquals(expected, stored.sha256());
        assertEquals(data.length, stored.sizeBytes());
    }

    @Test
    void rejectsPathTraversalAndOddIds() {
        for (String bad : new String[] {"../evil", "..\\evil", "a/b", "a.b", "", " ", "x".repeat(65)}) {
            assertThrows(IllegalArgumentException.class, () -> storage.begin(bad), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> storage.begin(null));
    }

    @Test
    void abortDeletesThePartialFile() throws Exception {
        EvidenceStorage.Upload upload = storage.begin("ev-2");
        upload.write(0, new byte[] {1, 2, 3});
        upload.abort();
        assertEquals(0, fileCount());
    }

    @Test
    void closingWithoutCommitDeletesThePartialFile() throws Exception {
        try (EvidenceStorage.Upload upload = storage.begin("ev-3")) {
            upload.write(0, new byte[] {1, 2, 3});
        }
        assertEquals(0, fileCount());
    }

    @Test
    void refusesToOverwriteAnExistingFile() throws Exception {
        try (EvidenceStorage.Upload upload = storage.begin("ev-4")) {
            upload.write(0, new byte[] {1});
            upload.commit();
        }
        assertThrows(FileAlreadyExistsException.class, () -> storage.begin("ev-4"));
    }

    @Test
    void secondUploadOfTheSameIdIsRefusedWhileOneIsRunning() throws Exception {
        try (EvidenceStorage.Upload first = storage.begin("ev-5")) {
            assertThrows(FileAlreadyExistsException.class, () -> storage.begin("ev-5"));
        }
    }

    @Test
    void rejectsAChunkWithTheWrongOffset() throws Exception {
        try (EvidenceStorage.Upload upload = storage.begin("ev-6")) {
            upload.write(0, new byte[] {1, 2});
            assertThrows(IllegalArgumentException.class, () -> upload.write(5, new byte[] {3}));
        }
    }

    @Test
    void rejectsFilesOverTheSizeLimit() throws Exception {
        EvidenceStorage small = new EvidenceStorage(dir.resolve("small"), 4);
        try (EvidenceStorage.Upload upload = small.begin("ev-7")) {
            assertThrows(IllegalArgumentException.class, () -> upload.write(0, new byte[5]));
        }
    }

    @Test
    void deleteRemovesTheStoredFile() throws Exception {
        try (EvidenceStorage.Upload upload = storage.begin("ev-8")) {
            upload.write(0, new byte[] {1});
            upload.commit();
        }
        assertTrue(storage.exists("ev-8"));
        assertTrue(storage.delete("ev-8"));
        assertFalse(storage.exists("ev-8"));
        assertFalse(storage.delete("ev-8"));
    }
}
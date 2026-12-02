package sealed.integrity.streaming;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

/**
 * Stores uploaded evidence files on the volume.
 *
 * Safety rules: the evidence id comes from a client, so it is validated before it is used in a path;
 * the final path must stay inside the storage root; a file is written as "<id>.part" and renamed to
 * "<id>" only on commit, so a failed or cancelled upload never leaves a half-written evidence file;
 * an existing file is never overwritten.
 */
public class EvidenceStorage {

    private static final Pattern VALID_ID = Pattern.compile("^[A-Za-z0-9-]{1,64}$");

    /** Result of a finished upload: lowercase hex SHA-256 and size in bytes. */
    public record StoredFile(String sha256, long sizeBytes) {
    }

    private final Path root;
    private final long maxBytes;

    public EvidenceStorage(Path root, long maxBytes) throws IOException {
        this.root = root.toAbsolutePath().normalize();
        this.maxBytes = maxBytes;
        Files.createDirectories(this.root);
    }

    static void requireValidId(String evidenceId) {
        if (evidenceId == null || !VALID_ID.matcher(evidenceId).matches()) {
            throw new IllegalArgumentException("invalid evidence id");
        }
    }

    private Path resolveInsideRoot(String fileName) {
        Path path = root.resolve(fileName).normalize();
        if (!path.startsWith(root)) {
            throw new IllegalArgumentException("invalid evidence id");
        }
        return path;
    }

    /** Starts an upload. Throws FileAlreadyExistsException if the evidence is stored or being uploaded. */
    public Upload begin(String evidenceId) throws IOException {
        requireValidId(evidenceId);
        Path finalPath = resolveInsideRoot(evidenceId);
        Path partPath = resolveInsideRoot(evidenceId + ".part");
        if (Files.exists(finalPath)) {
            throw new FileAlreadyExistsException(evidenceId);
        }
        // CREATE_NEW fails if another upload of the same id is running.
        OutputStream out = Files.newOutputStream(partPath, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        return new Upload(finalPath, partPath, out);
    }

    public boolean exists(String evidenceId) {
        requireValidId(evidenceId);
        return Files.exists(resolveInsideRoot(evidenceId));
    }

    /** Deletes a stored file (used after a hash mismatch). Returns false if there was nothing to delete. */
    public boolean delete(String evidenceId) throws IOException {
        requireValidId(evidenceId);
        return Files.deleteIfExists(resolveInsideRoot(evidenceId));
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** One running upload. Always use it in try-with-resources: close() discards an uncommitted upload. */
    public final class Upload implements AutoCloseable {

        private final Path finalPath;
        private final Path partPath;
        private final OutputStream out;
        private final MessageDigest digest = newSha256();
        private long size;
        private boolean finished;

        private Upload(Path finalPath, Path partPath, OutputStream out) {
            this.finalPath = finalPath;
            this.partPath = partPath;
            this.out = out;
        }

        /** Writes one chunk. The offset must equal the number of bytes already received. */
        public void write(long offset, byte[] data) throws IOException {
            if (finished) {
                throw new IllegalStateException("upload already finished");
            }
            if (offset != size) {
                throw new IllegalArgumentException("unexpected offset " + offset + ", expected " + size);
            }
            if (size + data.length > maxBytes) {
                throw new IllegalArgumentException("file too large");
            }
            out.write(data);
            digest.update(data);
            size += data.length;
        }

        /** Finishes the upload: digest() is called exactly once, here, then the file is published. */
        public StoredFile commit() throws IOException {
            if (finished) {
                throw new IllegalStateException("upload already finished");
            }
            out.close();
            Files.move(partPath, finalPath, StandardCopyOption.ATOMIC_MOVE);
            finished = true;
            return new StoredFile(HexFormat.of().formatHex(digest.digest()), size);
        }

        /** Discards the partial file. Safe to call several times. */
        public void abort() {
            if (finished) {
                return;
            }
            finished = true;
            try {
                out.close();
            } catch (IOException ignored) {
                // nothing more to do, the file is deleted below
            }
            try {
                Files.deleteIfExists(partPath);
            } catch (IOException ignored) {
                // best effort
            }
        }

        @Override
        public void close() {
            abort();
        }
    }
}
package sealed.integrity.hashing;

import com.google.protobuf.ByteString;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * SHA-256 computed chunk by chunk, while the chunks arrive (P3, core package).
 *
 * The digest is updated with every chunk and finished once, so a 50 MB file is hashed without being
 * held in memory and without being read a second time. The result is the same as hashing the whole
 * file in one call, whatever the chunk sizes are.
 *
 * Not thread-safe: one instance per upload. finish() can be called several times and always returns
 * the same value; update() after finish() is refused.
 */
public final class ChunkedSha256 {

    /** Chunk size used by the orchestrator (64 KB). */
    public static final int DEFAULT_CHUNK_SIZE = 64 * 1024;

    private static final Pattern SHA256_HEX = Pattern.compile("^[0-9a-f]{64}$");
    private static final HexFormat HEX = HexFormat.of();

    private final MessageDigest digest = newDigest();
    private long sizeBytes;
    private String result;

    public static ChunkedSha256 start() {
        return new ChunkedSha256();
    }

    public ChunkedSha256 update(byte[] chunk) {
        return update(chunk, 0, chunk.length);
    }

    public ChunkedSha256 update(byte[] chunk, int offset, int length) {
        requireOpen();
        digest.update(chunk, offset, length);
        sizeBytes += length;
        return this;
    }

    /** Hashes a protobuf chunk without copying it into a new array. */
    public ChunkedSha256 update(ByteString chunk) {
        requireOpen();
        for (ByteBuffer buffer : chunk.asReadOnlyByteBufferList()) {
            digest.update(buffer);
        }
        sizeBytes += chunk.size();
        return this;
    }

    /** Number of bytes hashed so far. */
    public long sizeBytes() {
        return sizeBytes;
    }

    /** Finishes the digest: lowercase hex, 64 characters. */
    public String finish() {
        if (result == null) {
            result = HEX.formatHex(digest.digest());
        }
        return result;
    }

    public boolean isFinished() {
        return result != null;
    }

    private void requireOpen() {
        if (result != null) {
            throw new IllegalStateException("hash already finished");
        }
    }

    // ---- static helpers ----

    /** One-shot hash of a byte array (used by tests and small payloads). */
    public static String of(byte[] data) {
        return start().update(data).finish();
    }

    public static String of(String text) {
        return of(text.getBytes(StandardCharsets.UTF_8));
    }

    /** Hashes a stream in chunks of chunkSize bytes; the stream is read once and not closed. */
    public static String of(InputStream in, int chunkSize) throws IOException {
        ChunkedSha256 hash = start();
        byte[] buffer = new byte[chunkSize];
        int read;
        while ((read = in.read(buffer)) != -1) {
            hash.update(buffer, 0, read);
        }
        return hash.finish();
    }

    /** True for 64 hexadecimal characters, in any case. */
    public static boolean isSha256Hex(String value) {
        return value != null && SHA256_HEX.matcher(value.toLowerCase(Locale.ROOT)).matches();
    }

    /** Trims and lowercases a hash; throws IllegalArgumentException if it is not a SHA-256 in hex. */
    public static String normalize(String value) {
        String trimmed = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (!SHA256_HEX.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("a SHA-256 must be 64 hexadecimal characters");
        }
        return trimmed;
    }

    /**
     * Compares two hashes (case-insensitive) in constant time, so the comparison does not leak how many
     * leading characters match. Invalid values never match.
     */
    public static boolean sameHash(String a, String b) {
        if (!isSha256Hex(a) || !isSha256Hex(b)) {
            return false;
        }
        return MessageDigest.isEqual(HEX.parseHex(a.toLowerCase(Locale.ROOT)), HEX.parseHex(b.toLowerCase(Locale.ROOT)));
    }

    private static MessageDigest newDigest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available in this JVM", e);
        }
    }
}

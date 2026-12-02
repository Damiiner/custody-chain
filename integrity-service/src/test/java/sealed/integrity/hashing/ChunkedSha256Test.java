package sealed.integrity.hashing;

import com.google.protobuf.ByteString;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChunkedSha256Test {

    // FIPS 180-2 test vectors
    private static final String SHA_EMPTY = "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855";
    private static final String SHA_ABC = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad";

    private static byte[] randomBytes(int size) {
        byte[] data = new byte[size];
        new Random(42).nextBytes(data);
        return data;
    }

    @Test
    void knownVectors() {
        assertThat(ChunkedSha256.of(new byte[0])).isEqualTo(SHA_EMPTY);
        assertThat(ChunkedSha256.of("abc")).isEqualTo(SHA_ABC);
    }

    @Test
    void chunkedHashEqualsOneShotHashWhateverTheChunkSize() {
        byte[] file = randomBytes(3 * ChunkedSha256.DEFAULT_CHUNK_SIZE + 123);
        String oneShot = ChunkedSha256.of(file);

        for (int chunkSize : new int[] {1, 7, 1000, ChunkedSha256.DEFAULT_CHUNK_SIZE, file.length}) {
            ChunkedSha256 hash = ChunkedSha256.start();
            for (int offset = 0; offset < file.length; offset += chunkSize) {
                hash.update(file, offset, Math.min(chunkSize, file.length - offset));
            }
            assertThat(hash.finish()).as("chunk size %d", chunkSize).isEqualTo(oneShot);
            assertThat(hash.sizeBytes()).isEqualTo(file.length);
        }
    }

    @Test
    void protobufChunksGiveTheSameHash() {
        byte[] file = randomBytes(200_000);
        ChunkedSha256 hash = ChunkedSha256.start();
        for (int offset = 0; offset < file.length; offset += ChunkedSha256.DEFAULT_CHUNK_SIZE) {
            int length = Math.min(ChunkedSha256.DEFAULT_CHUNK_SIZE, file.length - offset);
            hash.update(ByteString.copyFrom(file, offset, length));
        }
        assertThat(hash.finish()).isEqualTo(ChunkedSha256.of(file));
        assertThat(hash.sizeBytes()).isEqualTo(200_000);
    }

    @Test
    void streamIsHashedInChunks() throws IOException {
        byte[] file = randomBytes(150_000);
        assertThat(ChunkedSha256.of(new ByteArrayInputStream(file), ChunkedSha256.DEFAULT_CHUNK_SIZE))
                .isEqualTo(ChunkedSha256.of(file));
    }

    @Test
    void finishIsStableAndUpdateAfterFinishIsRefused() {
        ChunkedSha256 hash = ChunkedSha256.start().update("abc".getBytes());
        assertThat(hash.finish()).isEqualTo(SHA_ABC);
        assertThat(hash.finish()).isEqualTo(SHA_ABC);
        assertThat(hash.isFinished()).isTrue();
        assertThatThrownBy(() -> hash.update(new byte[] {1})).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void oneChangedByteChangesTheHash() {
        byte[] file = randomBytes(10_000);
        String original = ChunkedSha256.of(file);
        file[5_000] ^= 1;
        assertThat(ChunkedSha256.of(file)).isNotEqualTo(original);
    }

    @Test
    void hashComparisonIsCaseInsensitiveAndRejectsInvalidValues() {
        assertThat(ChunkedSha256.sameHash(SHA_ABC, SHA_ABC.toUpperCase())).isTrue();
        assertThat(ChunkedSha256.sameHash(SHA_ABC, SHA_EMPTY)).isFalse();
        assertThat(ChunkedSha256.sameHash(SHA_ABC, null)).isFalse();
        assertThat(ChunkedSha256.sameHash("abc", "abc")).isFalse();
    }

    @Test
    void normalizeTrimsLowercasesAndValidates() {
        assertThat(ChunkedSha256.normalize("  " + SHA_ABC.toUpperCase() + " ")).isEqualTo(SHA_ABC);
        assertThat(ChunkedSha256.isSha256Hex(SHA_ABC)).isTrue();
        assertThat(ChunkedSha256.isSha256Hex(SHA_ABC.substring(1))).isFalse();
        assertThat(ChunkedSha256.isSha256Hex("z" + SHA_ABC.substring(1))).isFalse();
        assertThatThrownBy(() -> ChunkedSha256.normalize("not-a-hash")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ChunkedSha256.normalize(null)).isInstanceOf(IllegalArgumentException.class);
    }
}

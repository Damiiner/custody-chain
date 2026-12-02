package sealed.ledger.chain;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * The hash chain of the ledger (section B2):
 * hash = SHA-256(previous hash + payload + timestamp), in lowercase hex.
 *
 * The first entry (index 0) uses a previous hash of 64 zeros. Each hash covers the previous one, so
 * editing an old entry changes its hash and breaks every entry after it.
 */
public final class HashChain {

    public static final String GENESIS_PREVIOUS_HASH = "0".repeat(64);

    private HashChain() {
    }

    public static String hash(String previousHash, String payload, String recordedAt) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(previousHash.getBytes(StandardCharsets.UTF_8));
            digest.update(payload.getBytes(StandardCharsets.UTF_8));
            digest.update(recordedAt.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available in this JVM", e);
        }
    }

    /**
     * Recomputes the whole chain from the first entry and returns the first entry that is broken.
     *
     * @param entries every entry, ordered by index
     */
    public static VerificationResult verify(List<? extends ChainLink> entries) {
        String expectedPrevious = GENESIS_PREVIOUS_HASH;
        long expectedIndex = 0;
        for (ChainLink entry : entries) {
            if (entry.index() != expectedIndex) {
                return VerificationResult.brokenAt(entries.size(), expectedIndex,
                        "entry " + expectedIndex + " is missing");
            }
            if (!expectedPrevious.equals(entry.previousHash())) {
                return VerificationResult.brokenAt(entries.size(), entry.index(),
                        "previous hash does not match the hash of entry " + (entry.index() - 1));
            }
            String recomputed = hash(entry.previousHash(), entry.payload(), entry.recordedAt());
            if (!recomputed.equals(entry.hash())) {
                return VerificationResult.brokenAt(entries.size(), entry.index(),
                        "stored hash does not match the recomputed hash (payload, timestamp or hash was edited)");
            }
            expectedPrevious = entry.hash();
            expectedIndex++;
        }
        return VerificationResult.intact(entries.size(), entries.isEmpty() ? null : expectedPrevious);
    }
}

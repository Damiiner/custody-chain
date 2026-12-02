package sealed.ledger.chain;

/**
 * Result of a full recomputation of the chain.
 *
 * @param valid            true when every entry is intact
 * @param entries          number of entries checked
 * @param firstBrokenIndex index of the first entry that no longer matches, null when valid
 * @param reason           why that entry is broken, null when valid
 * @param lastHash         hash of the last entry (the head of the chain), null for an empty ledger
 */
public record VerificationResult(boolean valid, long entries, Long firstBrokenIndex, String reason, String lastHash) {

    public static VerificationResult intact(long entries, String lastHash) {
        return new VerificationResult(true, entries, null, null, lastHash);
    }

    public static VerificationResult brokenAt(long entries, long index, String reason) {
        return new VerificationResult(false, entries, index, reason, null);
    }
}

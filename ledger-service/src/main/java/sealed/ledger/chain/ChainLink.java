package sealed.ledger.chain;

/** What the hash chain needs from one ledger entry. */
public interface ChainLink {

    long index();

    /** Event exactly as received (stored as TEXT, so recomputing the hash gives the same bytes). */
    String payload();

    /** ISO-8601 timestamp, stored as a string for the same reason. */
    String recordedAt();

    String previousHash();

    String hash();
}

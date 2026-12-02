package sealed.ledger.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import sealed.ledger.chain.ChainLink;

import java.util.UUID;

/**
 * One entry of the hash-chained ledger (table ledger_entries in ledger-db).
 *
 * payload and recorded_at are TEXT/VARCHAR on purpose: a JSONB or TIMESTAMP column would normalise the
 * value (key order, precision) and the recomputed hash would no longer match.
 */
@Entity
@Table(name = "ledger_entries")
public class LedgerEntry implements ChainLink {

    @Id
    @Column(name = "entry_index")
    private Long entryIndex;

    @Column(name = "event_id", nullable = false, unique = true)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 64)
    private String eventType;

    @Column(name = "evidence_id", length = 64)
    private String evidenceId;

    @Column(name = "payload", nullable = false, columnDefinition = "TEXT")
    private String payload;

    @Column(name = "recorded_at", nullable = false, length = 40)
    private String recordedAt;

    @Column(name = "previous_hash", nullable = false, length = 64)
    private String previousHash;

    @Column(name = "hash", nullable = false, length = 64, unique = true)
    private String hash;

    protected LedgerEntry() {
        // JPA
    }

    public LedgerEntry(long entryIndex, UUID eventId, String eventType, String evidenceId, String payload,
                       String recordedAt, String previousHash, String hash) {
        this.entryIndex = entryIndex;
        this.eventId = eventId;
        this.eventType = eventType;
        this.evidenceId = evidenceId;
        this.payload = payload;
        this.recordedAt = recordedAt;
        this.previousHash = previousHash;
        this.hash = hash;
    }

    @Override
    public long index() {
        return entryIndex;
    }

    public UUID eventId() {
        return eventId;
    }

    public String eventType() {
        return eventType;
    }

    public String evidenceId() {
        return evidenceId;
    }

    @Override
    public String payload() {
        return payload;
    }

    @Override
    public String recordedAt() {
        return recordedAt;
    }

    @Override
    public String previousHash() {
        return previousHash;
    }

    @Override
    public String hash() {
        return hash;
    }
}

package sealed.ledger.web;

import sealed.ledger.domain.LedgerEntry;

import java.util.UUID;

public record LedgerEntryResponse(long index, UUID eventId, String eventType, String evidenceId,
                                  String payload, String recordedAt, String previousHash, String hash) {

    public static LedgerEntryResponse of(LedgerEntry entry) {
        return new LedgerEntryResponse(entry.index(), entry.eventId(), entry.eventType(), entry.evidenceId(),
                entry.payload(), entry.recordedAt(), entry.previousHash(), entry.hash());
    }
}

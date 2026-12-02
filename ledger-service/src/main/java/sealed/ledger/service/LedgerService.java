package sealed.ledger.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sealed.ledger.chain.HashChain;
import sealed.ledger.chain.VerificationResult;
import sealed.ledger.domain.LedgerEntry;
import sealed.ledger.domain.LedgerEntryRepository;

import java.io.IOException;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The ledger: append an event at the end of the chain, list the entries, verify the chain.
 *
 * Appends come from a single AMQP consumer, so they are naturally sequential; the method is also
 * synchronized and entry_index is the primary key, so two appends can never take the same index.
 */
@Service
public class LedgerService {

    private static final Logger log = LoggerFactory.getLogger(LedgerService.class);

    private final LedgerEntryRepository repository;
    private final ObjectMapper objectMapper;
    private final Clock clock;

    public LedgerService(LedgerEntryRepository repository, ObjectMapper objectMapper, Clock clock) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.clock = clock;
    }

    /**
     * Appends one event. The raw JSON is stored exactly as received and is what the hash covers.
     * An event whose eventId is already in the ledger (a redelivery) is skipped.
     *
     * @throws InvalidEventException if the message is not a valid event (it must not be retried)
     */
    @Transactional
    public synchronized AppendResult append(String rawEvent) {
        EventHeader event = parse(rawEvent);

        Optional<LedgerEntry> existing = repository.findByEventId(event.eventId());
        if (existing.isPresent()) {
            log.info("Event {} ({}) already in the ledger at index {}: duplicate skipped",
                    event.eventId(), event.type(), existing.get().index());
            return new AppendResult(AppendResult.Outcome.DUPLICATE, existing.get().index(), existing.get().hash());
        }

        Optional<LedgerEntry> last = repository.findTopByOrderByEntryIndexDesc();
        long index = last.map(entry -> entry.index() + 1).orElse(0L);
        String previousHash = last.map(LedgerEntry::hash).orElse(HashChain.GENESIS_PREVIOUS_HASH);
        String recordedAt = clock.instant().toString();
        String hash = HashChain.hash(previousHash, rawEvent, recordedAt);

        repository.save(new LedgerEntry(index, event.eventId(), event.type(), event.evidenceId(),
                rawEvent, recordedAt, previousHash, hash));
        log.info("Ledger entry {} appended: {} (eventId={}, evidenceId={}) hash={}",
                index, event.type(), event.eventId(), event.evidenceId(), hash);
        return new AppendResult(AppendResult.Outcome.APPENDED, index, hash);
    }

    @Transactional(readOnly = true)
    public List<LedgerEntry> entries(String evidenceId) {
        if (evidenceId == null || evidenceId.isBlank()) {
            return repository.findAllByOrderByEntryIndexAsc();
        }
        return repository.findByEvidenceIdOrderByEntryIndexAsc(evidenceId);
    }

    @Transactional(readOnly = true)
    public LedgerEntry entry(long index) {
        return repository.findById(index).orElseThrow(() -> new EntryNotFoundException(index));
    }

    /** Recomputes the whole chain from the first entry (GET /api/v1/ledger/verify). */
    @Transactional(readOnly = true)
    public VerificationResult verify() {
        VerificationResult result = HashChain.verify(repository.findAllByOrderByEntryIndexAsc());
        if (result.valid()) {
            log.info("Ledger verified: {} entries intact", result.entries());
        } else {
            log.warn("Ledger verification FAILED at index {}: {}", result.firstBrokenIndex(), result.reason());
        }
        return result;
    }

    private record EventHeader(UUID eventId, String type, String evidenceId) {
    }

    private EventHeader parse(String rawEvent) {
        if (rawEvent == null || rawEvent.isBlank()) {
            throw new InvalidEventException("empty message");
        }
        JsonNode json;
        try {
            json = objectMapper.readTree(rawEvent);
        } catch (IOException e) {
            throw new InvalidEventException("message is not JSON", e);
        }
        if (json == null || !json.isObject()) {
            throw new InvalidEventException("message is not a JSON object");
        }
        UUID eventId;
        try {
            eventId = UUID.fromString(json.path("eventId").asText(""));
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("eventId is missing or not a UUID", e);
        }
        String type = json.path("type").asText("");
        if (type.isBlank() || type.length() > 64) {
            throw new InvalidEventException("type is missing or too long");
        }
        JsonNode evidence = json.get("evidenceId");
        String evidenceId = evidence == null || evidence.isNull() ? null : evidence.asText();
        if (evidenceId != null && evidenceId.length() > 64) {
            throw new InvalidEventException("evidenceId is too long");
        }
        return new EventHeader(eventId, type, evidenceId);
    }
}

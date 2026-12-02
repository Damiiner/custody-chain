package sealed.ledger.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import sealed.ledger.chain.HashChain;
import sealed.ledger.domain.LedgerEntry;
import sealed.ledger.domain.LedgerEntryRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class LedgerServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-02T10:15:30.123Z");
    private static final UUID EVENT = UUID.fromString("7d1f0c3a-1111-4c55-9a51-6c7d2b0e8f11");
    private static final UUID EVIDENCE = UUID.fromString("3f1c2d9e-0b7a-4c55-9a51-6c7d2b0e8f11");

    private LedgerEntryRepository repository;
    private LedgerService service;

    @BeforeEach
    void setUp() {
        repository = mock(LedgerEntryRepository.class);
        when(repository.findByEventId(any())).thenReturn(Optional.empty());
        when(repository.findTopByOrderByEntryIndexDesc()).thenReturn(Optional.empty());
        service = new LedgerService(repository, new ObjectMapper(), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    private static String event(UUID eventId) {
        return "{\"eventId\":\"" + eventId + "\",\"type\":\"admission.completed\",\"evidenceId\":\"" + EVIDENCE
                + "\",\"occurredAt\":\"2026-12-02T10:15:29Z\",\"payload\":{\"orderId\":\"ORD-1\"}}";
    }

    private LedgerEntry saved() {
        ArgumentCaptor<LedgerEntry> captor = ArgumentCaptor.forClass(LedgerEntry.class);
        verify(repository).save(captor.capture());
        return captor.getValue();
    }

    @Test
    void firstEventStartsTheChainWithSixtyFourZeros() {
        AppendResult result = service.append(event(EVENT));

        LedgerEntry entry = saved();
        assertThat(result.appended()).isTrue();
        assertThat(entry.index()).isZero();
        assertThat(entry.previousHash()).isEqualTo(HashChain.GENESIS_PREVIOUS_HASH);
        assertThat(entry.recordedAt()).isEqualTo("2026-12-02T10:15:30.123Z");
        assertThat(entry.hash()).isEqualTo(HashChain.hash("0".repeat(64), event(EVENT), "2026-12-02T10:15:30.123Z"));
        assertThat(result.hash()).isEqualTo(entry.hash());
    }

    @Test
    void nextEventIsChainedToTheLastEntry() {
        LedgerEntry last = new LedgerEntry(4, UUID.randomUUID(), "custody.transferred", EVIDENCE.toString(),
                "{}", "2026-12-01T00:00:00Z", "a".repeat(64), "b".repeat(64));
        when(repository.findTopByOrderByEntryIndexDesc()).thenReturn(Optional.of(last));

        service.append(event(EVENT));

        LedgerEntry entry = saved();
        assertThat(entry.index()).isEqualTo(5);
        assertThat(entry.previousHash()).isEqualTo("b".repeat(64));
    }

    @Test
    void payloadIsStoredExactlyAsReceived() {
        String raw = "{ \"type\" : \"admission.completed\",   \"eventId\":\"" + EVENT + "\", \"z\":1, \"a\":2 }";
        service.append(raw);

        LedgerEntry entry = saved();
        assertThat(entry.payload()).isEqualTo(raw);
        assertThat(entry.eventId()).isEqualTo(EVENT);
        assertThat(entry.eventType()).isEqualTo("admission.completed");
        assertThat(entry.evidenceId()).isNull();
    }

    @Test
    void redeliveredEventIdIsSkipped() {
        LedgerEntry existing = new LedgerEntry(2, EVENT, "admission.completed", EVIDENCE.toString(),
                event(EVENT), "2026-12-01T00:00:00Z", "a".repeat(64), "c".repeat(64));
        when(repository.findByEventId(EVENT)).thenReturn(Optional.of(existing));

        AppendResult result = service.append(event(EVENT));

        assertThat(result.outcome()).isEqualTo(AppendResult.Outcome.DUPLICATE);
        assertThat(result.index()).isEqualTo(2);
        verify(repository, never()).save(any());
    }

    @Test
    void invalidMessagesAreRefused() {
        for (String invalid : List.of("", "not json", "[1,2]", "{\"type\":\"admission.completed\"}",
                "{\"eventId\":\"not-a-uuid\",\"type\":\"admission.completed\"}",
                "{\"eventId\":\"" + EVENT + "\"}")) {
            assertThatThrownBy(() -> service.append(invalid)).as(invalid).isInstanceOf(InvalidEventException.class);
        }
        verify(repository, never()).save(any());
    }

    @Test
    void unknownIndexIsNotFound() {
        when(repository.findById(42L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.entry(42)).isInstanceOf(EntryNotFoundException.class);
    }

    @Test
    void entriesCanBeFilteredByEvidence() {
        service.entries(EVIDENCE.toString());
        verify(repository).findByEvidenceIdOrderByEntryIndexAsc(EVIDENCE.toString());
        service.entries(null);
        verify(repository).findAllByOrderByEntryIndexAsc();
    }
}

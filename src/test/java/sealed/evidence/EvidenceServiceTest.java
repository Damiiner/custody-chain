package sealed.evidence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sealed.evidence.domain.*;
import sealed.evidence.dto.TransferRequest;
import sealed.evidence.dto.UpdateEvidenceRequest;
import sealed.evidence.events.BrokerUnavailableException;
import sealed.evidence.events.EventPublisher;
import sealed.evidence.service.*;

/** Tests unitaires de la logique métier : règles de transfert et transitions de statut. */
class EvidenceServiceTest {

    private static final String HASH = "a".repeat(64);

    private EvidenceRepository evidenceRepo;
    private CustodyTransferRepository transferRepo;
    private EventPublisher publisher;
    private EvidenceService service;

    @BeforeEach
    void setUp() {
        evidenceRepo = mock(EvidenceRepository.class);
        transferRepo = mock(CustodyTransferRepository.class);
        publisher = mock(EventPublisher.class);
        service = new EvidenceService(evidenceRepo, transferRepo, publisher);
        when(evidenceRepo.save(any())).thenAnswer(i -> i.getArgument(0));
        when(transferRepo.saveAndFlush(any())).thenAnswer(i -> i.getArgument(0));
    }

    private Evidence stored(EvidenceStatus status) {
        Evidence e = new Evidence("order-1", "laptop", HASH, "inv-1");
        e.setStatus(status);
        when(evidenceRepo.findById(any())).thenReturn(Optional.of(e));
        return e;
    }

    @Test
    void transferOnPendingEvidenceIsRejected() {
        stored(EvidenceStatus.PENDING);
        assertThatThrownBy(() -> service.transfer(UUID.randomUUID(), new TransferRequest("inv-1", "inv-2", "x")))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(publisher);
    }

    @Test
    void transferMustStartFromCurrentHolder() {
        stored(EvidenceStatus.SEALED);
        assertThatThrownBy(() -> service.transfer(UUID.randomUUID(), new TransferRequest("someone-else", "inv-2", "x")))
                .isInstanceOf(ConflictException.class);
    }

    @Test
    void validTransferChangesHolderAndPublishesEvent() {
        Evidence e = stored(EvidenceStatus.SEALED);
        service.transfer(UUID.randomUUID(), new TransferRequest("inv-1", "inv-2", "lab analysis"));
        assertThat(e.getCurrentHolder()).isEqualTo("inv-2");
        verify(publisher).publish(eq("custody.transferred"), any(), any());
    }

    @Test
    void brokerFailureBubblesUpSoTheTransactionRollsBack() {
        stored(EvidenceStatus.SEALED);
        doThrow(new BrokerUnavailableException("down", null)).when(publisher).publish(any(), any(), any());
        assertThatThrownBy(() -> service.transfer(UUID.randomUUID(), new TransferRequest("inv-1", "inv-2", "x")))
                .isInstanceOf(BrokerUnavailableException.class);
    }

    @Test
    void pendingCanBeRejected() {
        Evidence e = stored(EvidenceStatus.PENDING);
        service.update(UUID.randomUUID(), new UpdateEvidenceRequest(null, EvidenceStatus.REJECTED));
        assertThat(e.getStatus()).isEqualTo(EvidenceStatus.REJECTED);
    }

    @Test
    void sealedOrRejectedAreFinal() {
        stored(EvidenceStatus.SEALED);
        assertThatThrownBy(() -> service.update(UUID.randomUUID(), new UpdateEvidenceRequest("new", null)))
                .isInstanceOf(ConflictException.class);
        assertThatThrownBy(() -> service.delete(UUID.randomUUID())).isInstanceOf(ConflictException.class);
    }

    @Test
    void patchCannotSetSealed() {
        stored(EvidenceStatus.PENDING);
        assertThatThrownBy(() -> service.update(UUID.randomUUID(), new UpdateEvidenceRequest(null, EvidenceStatus.SEALED)))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void sealIfPendingIgnoresRejectedEvidence() {
        Evidence e = stored(EvidenceStatus.REJECTED);
        service.sealIfPending(UUID.randomUUID());
        assertThat(e.getStatus()).isEqualTo(EvidenceStatus.REJECTED);
    }

    @Test
    void sealIfPendingSealsPendingEvidence() {
        Evidence e = stored(EvidenceStatus.PENDING);
        service.sealIfPending(UUID.randomUUID());
        assertThat(e.getStatus()).isEqualTo(EvidenceStatus.SEALED);
    }

    @Test
    void unknownEvidenceIsNotFound() {
        when(evidenceRepo.findById(any())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(NotFoundException.class);
    }
}

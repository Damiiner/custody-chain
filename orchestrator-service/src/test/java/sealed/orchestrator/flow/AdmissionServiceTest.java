package sealed.orchestrator.flow;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sealed.integrity.v1.UploadResult;
import sealed.integrity.v1.VerifyHashResponse;
import sealed.orchestrator.client.CourtClient;
import sealed.orchestrator.client.EvidenceClient;
import sealed.orchestrator.client.IntegrityClient;
import sealed.orchestrator.client.IntegrityFailureException;
import sealed.orchestrator.client.TransientIntegrityException;
import sealed.orchestrator.publisher.AdmissionEventPublisher;
import sealed.orchestrator.publisher.BrokerUnavailableException;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Unit tests (P1 flow, P5 fallback path): the admission sequence and its compensations. */
class AdmissionServiceTest {

    private static final String SHA = "c".repeat(64);
    private static final UUID EVIDENCE_ID = UUID.randomUUID();
    private final AdmissionMetadata metadata = new AdmissionMetadata("ORD-1", "Laptop of suspect", SHA);
    private final InputStream file = new ByteArrayInputStream(new byte[]{1, 2, 3});

    private CourtClient court;
    private EvidenceClient evidence;
    private IntegrityClient integrity;
    private AdmissionEventPublisher publisher;
    private AdmissionService service;

    @BeforeEach
    void setUp() {
        court = mock(CourtClient.class);
        evidence = mock(EvidenceClient.class);
        integrity = mock(IntegrityClient.class);
        publisher = mock(AdmissionEventPublisher.class);
        service = new AdmissionService(court, evidence, integrity, publisher);
        when(evidence.create(anyString(), anyString(), anyString(), anyString())).thenReturn(EVIDENCE_ID);
        when(integrity.upload(eq(EVIDENCE_ID.toString()), any()))
                .thenReturn(UploadResult.newBuilder().setSha256(SHA).setSizeBytes(3).build());
        when(integrity.verifyHash(EVIDENCE_ID.toString(), SHA))
                .thenReturn(VerifyHashResponse.newBuilder().setMatch(true).build());
    }

    @Test
    void happyPathRunsTheFiveStepsAndPublishes() {
        AdmissionService.AdmissionAccepted accepted = service.admit(metadata, file, "inv-1");

        assertThat(accepted.evidenceId()).isEqualTo(EVIDENCE_ID);
        verify(court).validateSeizureOrder("ORD-1");
        verify(evidence).create("ORD-1", "Laptop of suspect", SHA, "inv-1");
        verify(integrity).verifyHash(EVIDENCE_ID.toString(), SHA);
        verify(publisher).publishAdmissionCompleted(eq(EVIDENCE_ID), anyMap());
        verify(evidence, never()).reject(any());
    }

    @Test
    void hashMismatchRejectsEvidenceAndAnswers422() {
        when(integrity.verifyHash(EVIDENCE_ID.toString(), SHA)).thenThrow(new HashMismatchException("DATA_LOSS"));

        assertThatThrownBy(() -> service.admit(metadata, file, "inv-1"))
                .isInstanceOf(HashMismatchException.class)
                .satisfies(e -> assertThat(((AdmissionException) e).status().value()).isEqualTo(422));
        verify(evidence).reject(EVIDENCE_ID);
        verify(publisher, never()).publishAdmissionCompleted(any(), anyMap());
    }

    @Test
    void courtFaultAnswers422AndCreatesNothing() {
        when(court.validateSeizureOrder("ORD-1")).thenThrow(new CourtRejectedException("OrderExpiredFault: expired"));

        assertThatThrownBy(() -> service.admit(metadata, file, "inv-1")).isInstanceOf(CourtRejectedException.class);
        verifyNoInteractions(evidence, integrity, publisher);
    }

    @Test
    void courtUnavailableAnswers503WithRetryAfterAndCreatesNothing() {
        when(court.validateSeizureOrder("ORD-1"))
                .thenThrow(new CourtUnavailableException("breaker open", null));

        assertThatThrownBy(() -> service.admit(metadata, file, "inv-1"))
                .isInstanceOf(CourtUnavailableException.class)
                .satisfies(e -> {
                    assertThat(((AdmissionException) e).status().value()).isEqualTo(503);
                    assertThat(((AdmissionException) e).retryAfterSeconds()).isEqualTo(15);
                });
        verifyNoInteractions(evidence, integrity, publisher);
    }

    @Test
    void failedUploadRejectsEvidenceAndAnswers503() {
        when(integrity.upload(eq(EVIDENCE_ID.toString()), any()))
                .thenThrow(new IntegrityFailureException("DEADLINE_EXCEEDED", null));

        assertThatThrownBy(() -> service.admit(metadata, file, "inv-1")).isInstanceOf(ServiceUnavailableException.class);
        verify(evidence).reject(EVIDENCE_ID);
        verify(integrity, never()).verifyHash(anyString(), anyString());
    }

    @Test
    void verificationUnavailableAfterRetriesRejectsAndAnswers503() {
        when(integrity.verifyHash(EVIDENCE_ID.toString(), SHA))
                .thenThrow(new TransientIntegrityException("UNAVAILABLE", null));

        assertThatThrownBy(() -> service.admit(metadata, file, "inv-1"))
                .isInstanceOf(ServiceUnavailableException.class)
                .isNotInstanceOf(HashMismatchException.class);
        verify(evidence).reject(EVIDENCE_ID);
    }

    @Test
    void brokerDownAnswers503AndLeavesEvidencePending() {
        when(publisher.publishAdmissionCompleted(eq(EVIDENCE_ID), anyMap()))
                .thenThrow(new BrokerUnavailableException("no confirm", null));

        assertThatThrownBy(() -> service.admit(metadata, file, "inv-1")).isInstanceOf(BrokerUnavailableException.class);
        verify(evidence, never()).reject(any());
    }

    @Test
    void invalidMetadataAnswers400BeforeAnyCall() {
        AdmissionMetadata bad = new AdmissionMetadata("", "x", "not-a-hash");
        assertThatThrownBy(() -> service.admit(bad, file, "inv-1"))
                .isInstanceOf(InvalidMetadataException.class)
                .hasMessageContaining("orderId")
                .hasMessageContaining("declaredSha256");
        verifyNoInteractions(court, evidence, integrity, publisher);
    }
}

package sealed.orchestrator.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import sealed.court.ws.SeizureOrder;
import sealed.court.ws.ValidateSeizureOrderResponse;
import sealed.orchestrator.client.CourtClient;
import sealed.orchestrator.client.IntegrityFailureException;
import sealed.orchestrator.client.TransientIntegrityException;
import sealed.orchestrator.flow.CourtRejectedException;
import sealed.orchestrator.flow.CourtUnavailableException;
import sealed.orchestrator.flow.HashMismatchException;

import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@TestPropertySource(properties = {
        "resilience4j.retry.instances.court.wait-duration=10ms",
        "resilience4j.retry.instances.verifyHash.wait-duration=10ms",
        "resilience4j.circuitbreaker.instances.court.wait-duration-in-open-state=1s"
})
class CourtResilienceTest {

    @MockBean
    private WebServiceTemplate courtWebServiceTemplate;

    @Autowired
    private CourtClient courtClient;

    @Autowired
    private CircuitBreakerRegistry circuitBreakerRegistry;

    @Autowired
    private RetryRegistry retryRegistry;

    private CircuitBreaker courtBreaker;

    @BeforeEach
    void resetBreaker() {
        courtBreaker = circuitBreakerRegistry.circuitBreaker("court");
        courtBreaker.reset();
    }

    private static ValidateSeizureOrderResponse okResponse(String orderId) {
        SeizureOrder order = new SeizureOrder();
        order.setOrderId(orderId);
        order.setCaseNumber("CASE-1");
        ValidateSeizureOrderResponse resp = new ValidateSeizureOrderResponse();
        resp.setValid(true);
        resp.setOrder(order);
        return resp;
    }

    @Test
    void retriesThreeTimesOnIoErrorThenFallsBackWith503() {
        when(courtWebServiceTemplate.marshalSendAndReceive(any()))
                .thenThrow(new WebServiceIOException("timeout"));

        assertThatThrownBy(() -> courtClient.validateSeizureOrder("ORD-1"))
                .isInstanceOf(CourtUnavailableException.class)
                .satisfies(e -> {
                    CourtUnavailableException cue = (CourtUnavailableException) e;
                    assertThat(cue.status().value()).isEqualTo(503);
                    assertThat(cue.retryAfterSeconds()).isEqualTo(15);
                });

        verify(courtWebServiceTemplate, times(3)).marshalSendAndReceive(any());
    }

    @Test
    void soapFaultIsNeverRetriedAndDoesNotOpenBreaker() {
        SoapFaultClientException soapFault = mock(SoapFaultClientException.class);
        when(soapFault.getFaultStringOrReason()).thenReturn("OrderExpiredFault: expired");
        when(courtWebServiceTemplate.marshalSendAndReceive(any())).thenThrow(soapFault);

        for (int i = 0; i < 6; i++) {
            assertThatThrownBy(() -> courtClient.validateSeizureOrder("ORD-EXP"))
                    .isInstanceOf(CourtRejectedException.class);
        }

        verify(courtWebServiceTemplate, times(6)).marshalSendAndReceive(any());
        assertThat(courtBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void breakerOpensAfterFiveFailuresShortCircuitsAndRecoversViaHalfOpen() {
        when(courtWebServiceTemplate.marshalSendAndReceive(any()))
                .thenThrow(new WebServiceIOException("court down"));

        for (int i = 0; i < 5; i++) {
            assertThatThrownBy(() -> courtClient.validateSeizureOrder("ORD-DOWN"))
                    .isInstanceOf(CourtUnavailableException.class);
        }
        assertThat(courtBreaker.getState()).isEqualTo(CircuitBreaker.State.OPEN);
        verify(courtWebServiceTemplate, times(15)).marshalSendAndReceive(any());

        // While OPEN, calls fail fast without touching courtWebServiceTemplate
        assertThatThrownBy(() -> courtClient.validateSeizureOrder("ORD-FAST"))
                .isInstanceOf(CourtUnavailableException.class)
                .hasMessageContaining("OPEN");
        verify(courtWebServiceTemplate, times(15)).marshalSendAndReceive(any());

        // Simulate court coming back and breaker entering HALF_OPEN -> 3 successes close it
        doReturn(okResponse("ORD-OK")).when(courtWebServiceTemplate).marshalSendAndReceive(any());
        courtBreaker.transitionToHalfOpenState();
        for (int i = 0; i < 3; i++) {
            CourtClient.ValidatedOrder validated = courtClient.validateSeizureOrder("ORD-OK");
            assertThat(validated.orderId()).isEqualTo("ORD-OK");
        }
        assertThat(courtBreaker.getState()).isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    void verifyHashRetryOnlyRetriesTransientIntegrityExceptions() {
        Retry verifyRetry = retryRegistry.retry("verifyHash");

        AtomicInteger transientAttempts = new AtomicInteger();
        assertThatThrownBy(() -> Retry.decorateSupplier(verifyRetry, () -> {
            transientAttempts.incrementAndGet();
            throw new TransientIntegrityException("UNAVAILABLE", null);
        }).get()).isInstanceOf(TransientIntegrityException.class);
        assertThat(transientAttempts.get()).isEqualTo(3);

        AtomicInteger mismatchAttempts = new AtomicInteger();
        assertThatThrownBy(() -> Retry.decorateSupplier(verifyRetry, () -> {
            mismatchAttempts.incrementAndGet();
            throw new HashMismatchException("DATA_LOSS");
        }).get()).isInstanceOf(HashMismatchException.class);
        assertThat(mismatchAttempts.get()).isEqualTo(1);

        AtomicInteger notFoundAttempts = new AtomicInteger();
        assertThatThrownBy(() -> Retry.decorateSupplier(verifyRetry, () -> {
            notFoundAttempts.incrementAndGet();
            throw new IntegrityFailureException("NOT_FOUND", null);
        }).get()).isInstanceOf(IntegrityFailureException.class);
        assertThat(notFoundAttempts.get()).isEqualTo(1);
    }
}

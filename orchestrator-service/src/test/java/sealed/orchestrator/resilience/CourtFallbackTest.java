package sealed.orchestrator.resilience;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import org.junit.jupiter.api.Test;
import org.springframework.ws.client.WebServiceIOException;
import sealed.orchestrator.flow.CourtRejectedException;
import sealed.orchestrator.flow.CourtUnavailableException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CourtFallbackTest {

    private final CourtFallback fallback = new CourtFallback();

    @Test
    void rethrowsBusinessSoapFaultUnchanged() {
        CourtRejectedException rejected = new CourtRejectedException("OrderExpiredFault: expired");

        assertThatThrownBy(() -> fallback.handleFailure("ORD-1", rejected))
                .isSameAs(rejected);
    }

    @Test
    void openBreakerReturns503WithRetryAfter() {
        CircuitBreaker breaker = CircuitBreaker.ofDefaults("court");
        breaker.transitionToOpenState();
        CallNotPermittedException openEx = CallNotPermittedException.createCallNotPermittedException(breaker);

        assertThatThrownBy(() -> fallback.handleFailure("ORD-1", openEx))
                .isInstanceOf(CourtUnavailableException.class)
                .hasMessageContaining("OPEN")
                .satisfies(e -> {
                    CourtUnavailableException cue = (CourtUnavailableException) e;
                    assertThat(cue.status().value()).isEqualTo(503);
                    assertThat(cue.retryAfterSeconds()).isEqualTo(15);
                });
    }

    @Test
    void ioErrorReturns503WithRetryAfter() {
        WebServiceIOException io = new WebServiceIOException("Connection refused");

        assertThatThrownBy(() -> fallback.handleFailure("ORD-1", io))
                .isInstanceOf(CourtUnavailableException.class)
                .hasMessageContaining("Connection refused")
                .satisfies(e -> {
                    CourtUnavailableException cue = (CourtUnavailableException) e;
                    assertThat(cue.status().value()).isEqualTo(503);
                    assertThat(cue.retryAfterSeconds()).isEqualTo(15);
                });
    }
}

package sealed.orchestrator.resilience;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import sealed.orchestrator.flow.CourtRejectedException;
import sealed.orchestrator.flow.CourtUnavailableException;

@Component
public class CourtFallback {

    private static final Logger log = LoggerFactory.getLogger(CourtFallback.class);

    public <T> T handleFailure(String orderId, Throwable cause) {
        if (cause instanceof CourtRejectedException rejected) {
            throw rejected;
        }
        if (cause instanceof CallNotPermittedException) {
            log.warn("Court circuit breaker is OPEN for order {}; rejecting fast with 503", orderId);
            throw new CourtUnavailableException(
                    "court-service circuit breaker is OPEN; retry in "
                            + CourtUnavailableException.RETRY_AFTER_SECONDS + " s", cause);
        }
        log.warn("court-service unavailable for order {} after retries: {}", orderId, cause.getMessage());
        throw new CourtUnavailableException(
                "court-service is unavailable (" + cause.getMessage() + "); retry in "
                        + CourtUnavailableException.RETRY_AFTER_SECONDS + " s", cause);
    }
}

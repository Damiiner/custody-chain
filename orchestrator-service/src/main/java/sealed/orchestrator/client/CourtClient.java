package sealed.orchestrator.client;

import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import io.github.resilience4j.retry.annotation.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import sealed.court.ws.ValidateSeizureOrderRequest;
import sealed.court.ws.ValidateSeizureOrderResponse;
import sealed.orchestrator.flow.CourtRejectedException;
import sealed.orchestrator.resilience.CourtFallback;

/**
 * SOAP client of court-service (P1), section B5 call 1.
 * A SOAP Fault is a business answer (order not found, expired or revoked): answered 422, never retried.
 * I/O errors are retried (3 attempts, exponential backoff) behind the Resilience4j circuit breaker
 * and fall back to 503 with Retry-After: 15.
 */
@Component
public class CourtClient {

    private static final Logger log = LoggerFactory.getLogger(CourtClient.class);

    private final WebServiceTemplate courtWebServiceTemplate;
    private final CourtFallback courtFallback;

    public CourtClient(WebServiceTemplate courtWebServiceTemplate, CourtFallback courtFallback) {
        this.courtWebServiceTemplate = courtWebServiceTemplate;
        this.courtFallback = courtFallback;
    }

    public record ValidatedOrder(String orderId, String caseNumber) {
    }

    @CircuitBreaker(name = "court", fallbackMethod = "validateFallback")
    @Retry(name = "court")
    public ValidatedOrder validateSeizureOrder(String orderId) {
        ValidateSeizureOrderRequest request = new ValidateSeizureOrderRequest();
        request.setOrderId(orderId);
        try {
            ValidateSeizureOrderResponse response =
                    (ValidateSeizureOrderResponse) courtWebServiceTemplate.marshalSendAndReceive(request);
            return new ValidatedOrder(response.getOrder().getOrderId(), response.getOrder().getCaseNumber());
        } catch (SoapFaultClientException fault) {
            log.info("Court refused order {}: {}", orderId, fault.getFaultStringOrReason());
            throw new CourtRejectedException(fault.getFaultStringOrReason(), fault);
        }
    }

    @SuppressWarnings("unused")
    private ValidatedOrder validateFallback(String orderId, Throwable cause) {
        return courtFallback.handleFailure(orderId, cause);
    }
}

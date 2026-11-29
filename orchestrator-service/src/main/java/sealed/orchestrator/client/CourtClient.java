package sealed.orchestrator.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import sealed.court.ws.ValidateSeizureOrderRequest;
import sealed.court.ws.ValidateSeizureOrderResponse;
import sealed.orchestrator.flow.CourtRejectedException;
import sealed.orchestrator.flow.CourtUnavailableException;

/**
 * SOAP client of court-service (P1), section B5 call 1.
 * A SOAP Fault is a business answer (order not found, expired or revoked): answered 422.
 * An I/O error (court-service unreachable, timeout) is answered 503 with Retry-After.
 * Retry, circuit breaker and fallback are added on top of this client by P5 (resilience part 2).
 */
@Component
public class CourtClient {

    private static final Logger log = LoggerFactory.getLogger(CourtClient.class);

    private final WebServiceTemplate courtWebServiceTemplate;

    public CourtClient(WebServiceTemplate courtWebServiceTemplate) {
        this.courtWebServiceTemplate = courtWebServiceTemplate;
    }

    public record ValidatedOrder(String orderId, String caseNumber) {
    }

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
        } catch (WebServiceIOException e) {
            log.warn("court-service unreachable for order {}: {}", orderId, e.getMessage());
            throw new CourtUnavailableException("court-service is unavailable (" + e.getMessage() + "); retry in "
                    + CourtUnavailableException.RETRY_AFTER_SECONDS + " s", e);
        }
    }
}

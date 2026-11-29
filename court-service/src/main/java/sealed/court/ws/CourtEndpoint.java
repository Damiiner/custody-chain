package sealed.court.ws;

import org.springframework.ws.server.endpoint.annotation.Endpoint;
import org.springframework.ws.server.endpoint.annotation.PayloadRoot;
import org.springframework.ws.server.endpoint.annotation.RequestPayload;
import org.springframework.ws.server.endpoint.annotation.ResponsePayload;
import sealed.court.config.WebServiceConfig;
import sealed.court.domain.SeizureOrderEntity;
import sealed.court.service.SeizureOrderService;

/** SOAP endpoint: the three operations of court.xsd. Faults are built by OrderFaultResolver. */
@Endpoint
public class CourtEndpoint {

    private static final String NS = WebServiceConfig.NAMESPACE;

    private final SeizureOrderService service;

    public CourtEndpoint(SeizureOrderService service) {
        this.service = service;
    }

    @PayloadRoot(namespace = NS, localPart = "IssueSeizureOrderRequest")
    @ResponsePayload
    public IssueSeizureOrderResponse issue(@RequestPayload IssueSeizureOrderRequest request) {
        SeizureOrderEntity order = service.issue(
                request.getIssuer(),
                request.getCaseNumber(),
                XmlDates.toLocalDate(request.getValidFrom()),
                XmlDates.toLocalDate(request.getValidUntil()));
        IssueSeizureOrderResponse response = new IssueSeizureOrderResponse();
        response.setOrder(toXml(order));
        return response;
    }

    @PayloadRoot(namespace = NS, localPart = "ValidateSeizureOrderRequest")
    @ResponsePayload
    public ValidateSeizureOrderResponse validate(@RequestPayload ValidateSeizureOrderRequest request) {
        SeizureOrderEntity order = service.validate(request.getOrderId());
        ValidateSeizureOrderResponse response = new ValidateSeizureOrderResponse();
        response.setValid(true);
        response.setOrder(toXml(order));
        return response;
    }

    @PayloadRoot(namespace = NS, localPart = "RevokeSeizureOrderRequest")
    @ResponsePayload
    public RevokeSeizureOrderResponse revoke(@RequestPayload RevokeSeizureOrderRequest request) {
        SeizureOrderEntity order = service.revoke(request.getOrderId(), request.getReason());
        RevokeSeizureOrderResponse response = new RevokeSeizureOrderResponse();
        response.setOrder(toXml(order));
        return response;
    }

    static SeizureOrder toXml(SeizureOrderEntity entity) {
        SeizureOrder order = new SeizureOrder();
        order.setOrderId(entity.getOrderId());
        order.setIssuer(entity.getIssuer());
        order.setCaseNumber(entity.getCaseNumber());
        order.setValidFrom(XmlDates.toXml(entity.getValidFrom()));
        order.setValidUntil(XmlDates.toXml(entity.getValidUntil()));
        order.setStatus(OrderStatus.valueOf(entity.getStatus().name()));
        return order;
    }
}

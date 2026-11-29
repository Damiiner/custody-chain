package sealed.court.service;

public class OrderRevokedException extends OrderFaultException {

    public OrderRevokedException(String orderId, String message) {
        super(orderId, message);
    }

    @Override
    public String faultName() {
        return "OrderRevokedFault";
    }

    @Override
    public String faultCode() {
        return "ORDER_REVOKED";
    }
}

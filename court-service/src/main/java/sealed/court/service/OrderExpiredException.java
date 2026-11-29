package sealed.court.service;

public class OrderExpiredException extends OrderFaultException {

    public OrderExpiredException(String orderId, String message) {
        super(orderId, message);
    }

    @Override
    public String faultName() {
        return "OrderExpiredFault";
    }

    @Override
    public String faultCode() {
        return "ORDER_EXPIRED";
    }
}

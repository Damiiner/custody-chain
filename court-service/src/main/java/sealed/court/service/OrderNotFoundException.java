package sealed.court.service;

public class OrderNotFoundException extends OrderFaultException {

    public OrderNotFoundException(String orderId, String message) {
        super(orderId, message);
    }

    @Override
    public String faultName() {
        return "OrderNotFoundFault";
    }

    @Override
    public String faultCode() {
        return "ORDER_NOT_FOUND";
    }
}

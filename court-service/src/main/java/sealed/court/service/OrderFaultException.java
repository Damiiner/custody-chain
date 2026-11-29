package sealed.court.service;

/**
 * A business answer from the court (not a technical error). Mapped to a SOAP Fault
 * with an OrderFaultDetail element by {@link sealed.court.ws.OrderFaultResolver}.
 * Callers must never retry these.
 */
public abstract class OrderFaultException extends RuntimeException {

    private final String orderId;

    protected OrderFaultException(String orderId, String message) {
        super(message);
        this.orderId = orderId;
    }

    public String getOrderId() {
        return orderId;
    }

    /** Fault name as it appears at the start of the SOAP faultstring. */
    public abstract String faultName();

    /** Value of the FaultCode enumeration in court.xsd. */
    public abstract String faultCode();
}

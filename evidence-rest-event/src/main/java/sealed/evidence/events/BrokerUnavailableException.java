package sealed.evidence.events;

public class BrokerUnavailableException extends RuntimeException {
    public BrokerUnavailableException(String message, Throwable cause) { super(message, cause); }
}

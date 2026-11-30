package sealed.orchestrator.publisher;

import sealed.orchestrator.flow.ServiceUnavailableException;

public class BrokerUnavailableException extends ServiceUnavailableException {

    public BrokerUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}

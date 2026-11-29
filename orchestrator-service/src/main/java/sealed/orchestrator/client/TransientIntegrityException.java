package sealed.orchestrator.client;

/** UNAVAILABLE or DEADLINE_EXCEEDED from integrity-service: VerifyHash retries on this only. */
public class TransientIntegrityException extends RuntimeException {
    public TransientIntegrityException(String message, Throwable cause) {
        super(message, cause);
    }
}

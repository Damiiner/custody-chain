package sealed.orchestrator.client;

/** Upload not completed, or a non-retryable gRPC status other than DATA_LOSS. */
public class IntegrityFailureException extends RuntimeException {
    public IntegrityFailureException(String message, Throwable cause) {
        super(message, cause);
    }
}

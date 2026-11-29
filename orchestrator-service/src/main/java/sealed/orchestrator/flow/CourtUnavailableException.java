package sealed.orchestrator.flow;

/** court-service unreachable after retries, or circuit breaker OPEN: 503 with Retry-After: 15. */
public class CourtUnavailableException extends ServiceUnavailableException {

    public static final int RETRY_AFTER_SECONDS = 15;

    public CourtUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public Integer retryAfterSeconds() {
        return RETRY_AFTER_SECONDS;
    }
}

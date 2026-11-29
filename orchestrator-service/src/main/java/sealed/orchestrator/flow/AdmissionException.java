package sealed.orchestrator.flow;

import org.springframework.http.HttpStatus;

/** Base of every admission failure; carries the HTTP status of the RFC 7807 answer. */
public abstract class AdmissionException extends RuntimeException {

    protected AdmissionException(String message, Throwable cause) {
        super(message, cause);
    }

    public abstract HttpStatus status();

    public abstract String title();

    /** Seconds for the Retry-After header, or null. */
    public Integer retryAfterSeconds() {
        return null;
    }
}

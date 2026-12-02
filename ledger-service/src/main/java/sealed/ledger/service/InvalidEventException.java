package sealed.ledger.service;

/** The message is not an event of the shared format (eventId UUID, type, evidenceId, occurredAt, payload). */
public class InvalidEventException extends RuntimeException {

    public InvalidEventException(String message) {
        super(message);
    }

    public InvalidEventException(String message, Throwable cause) {
        super(message, cause);
    }
}

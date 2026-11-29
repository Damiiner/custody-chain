package sealed.orchestrator.flow;

import org.springframework.http.HttpStatus;

public class InvalidMetadataException extends AdmissionException {

    public InvalidMetadataException(String message) {
        super(message, null);
    }

    public InvalidMetadataException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.BAD_REQUEST;
    }

    @Override
    public String title() {
        return "Invalid admission metadata";
    }
}

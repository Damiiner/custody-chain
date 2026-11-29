package sealed.orchestrator.flow;

import org.springframework.http.HttpStatus;

public class HashMismatchException extends AdmissionException {

    public HashMismatchException(String message) {
        super(message, null);
    }

    public HashMismatchException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.UNPROCESSABLE_ENTITY;
    }

    @Override
    public String title() {
        return "Hash mismatch: evidence rejected";
    }
}

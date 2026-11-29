package sealed.orchestrator.flow;

import org.springframework.http.HttpStatus;

public class ServiceUnavailableException extends AdmissionException {

    public ServiceUnavailableException(String message) {
        super(message, null);
    }

    public ServiceUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.SERVICE_UNAVAILABLE;
    }

    @Override
    public String title() {
        return "Admission could not be completed";
    }
}

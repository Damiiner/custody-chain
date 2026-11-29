package sealed.orchestrator.flow;

import org.springframework.http.HttpStatus;

public class AdmissionNotFoundException extends AdmissionException {

    public AdmissionNotFoundException(String message) {
        super(message, null);
    }

    public AdmissionNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.NOT_FOUND;
    }

    @Override
    public String title() {
        return "Admission not found";
    }
}

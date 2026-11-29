package sealed.orchestrator.flow;

import org.springframework.http.HttpStatus;

public class CourtRejectedException extends AdmissionException {

    public CourtRejectedException(String message) {
        super(message, null);
    }

    public CourtRejectedException(String message, Throwable cause) {
        super(message, cause);
    }

    @Override
    public HttpStatus status() {
        return HttpStatus.UNPROCESSABLE_ENTITY;
    }

    @Override
    public String title() {
        return "Seizure order refused by the court";
    }
}

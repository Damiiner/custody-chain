package sealed.evidence.service;

public class NotFoundException extends RuntimeException {
    public NotFoundException(String message) { super(message); }
}

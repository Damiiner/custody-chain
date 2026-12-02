package sealed.ledger.service;

public class EntryNotFoundException extends RuntimeException {

    public EntryNotFoundException(long index) {
        super("no ledger entry with index " + index);
    }
}

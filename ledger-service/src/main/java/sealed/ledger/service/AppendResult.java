package sealed.ledger.service;

/** Outcome of an append: a new entry, or a redelivered event that is already in the ledger. */
public record AppendResult(Outcome outcome, long index, String hash) {

    public enum Outcome { APPENDED, DUPLICATE }

    public boolean appended() {
        return outcome == Outcome.APPENDED;
    }
}

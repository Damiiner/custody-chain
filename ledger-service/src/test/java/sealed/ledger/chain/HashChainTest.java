package sealed.ledger.chain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Chain construction and tamper detection at index N. */
class HashChainTest {

    record Link(long index, String payload, String recordedAt, String previousHash, String hash) implements ChainLink {
    }

    /** A correct chain of n entries, built the same way as LedgerService. */
    static List<Link> chainOf(int n) {
        List<Link> links = new ArrayList<>();
        String previous = HashChain.GENESIS_PREVIOUS_HASH;
        for (int i = 0; i < n; i++) {
            String payload = "{\"eventId\":\"e-" + i + "\",\"type\":\"custody.transferred\",\"payload\":{\"to\":\"inv-" + i + "\"}}";
            String recordedAt = "2026-12-02T10:00:0" + i + "Z";
            String hash = HashChain.hash(previous, payload, recordedAt);
            links.add(new Link(i, payload, recordedAt, previous, hash));
            previous = hash;
        }
        return links;
    }

    @Test
    void hashIsSha256OfPreviousHashPayloadAndTimestamp() {
        // printf '%s' "$(printf '0%.0s' {1..64}){}2026-01-01T00:00:00Z" | sha256sum
        assertThat(HashChain.hash(HashChain.GENESIS_PREVIOUS_HASH, "{}", "2026-01-01T00:00:00Z"))
                .isEqualTo("1983daca245b7453ed4c49dfd69758cc5a6cdaee66615c17a44ec643440e1c94");
    }

    @Test
    void firstEntryUsesSixtyFourZerosAndEachEntryCoversThePreviousHash() {
        List<Link> chain = chainOf(3);
        assertThat(chain.get(0).previousHash()).isEqualTo("0".repeat(64));
        assertThat(chain.get(1).previousHash()).isEqualTo(chain.get(0).hash());
        assertThat(chain.get(2).previousHash()).isEqualTo(chain.get(1).hash());
    }

    @Test
    void intactChainIsValid() {
        List<Link> chain = chainOf(5);
        VerificationResult result = HashChain.verify(chain);
        assertThat(result.valid()).isTrue();
        assertThat(result.entries()).isEqualTo(5);
        assertThat(result.firstBrokenIndex()).isNull();
        assertThat(result.lastHash()).isEqualTo(chain.get(4).hash());
    }

    @Test
    void emptyLedgerIsValid() {
        VerificationResult result = HashChain.verify(List.of());
        assertThat(result.valid()).isTrue();
        assertThat(result.entries()).isZero();
        assertThat(result.lastHash()).isNull();
    }

    @Test
    void editedPayloadIsDetectedAtExactlyThatIndex() {
        for (int n = 0; n < 5; n++) {
            List<Link> chain = chainOf(5);
            Link original = chain.get(n);
            chain.set(n, new Link(n, original.payload().replace("inv-" + n, "inv-666"), original.recordedAt(),
                    original.previousHash(), original.hash()));

            VerificationResult result = HashChain.verify(chain);

            assertThat(result.valid()).isFalse();
            assertThat(result.firstBrokenIndex()).as("tampered index").isEqualTo(n);
        }
    }

    @Test
    void editedTimestampIsDetected() {
        List<Link> chain = chainOf(4);
        Link original = chain.get(2);
        chain.set(2, new Link(2, original.payload(), "2020-01-01T00:00:00Z", original.previousHash(), original.hash()));
        assertThat(HashChain.verify(chain).firstBrokenIndex()).isEqualTo(2);
    }

    @Test
    void recomputingTheEditedEntryHashBreaksTheNextEntry() {
        List<Link> chain = chainOf(4);
        Link original = chain.get(1);
        String forgedPayload = original.payload().replace("inv-1", "inv-666");
        String forgedHash = HashChain.hash(original.previousHash(), forgedPayload, original.recordedAt());
        chain.set(1, new Link(1, forgedPayload, original.recordedAt(), original.previousHash(), forgedHash));

        VerificationResult result = HashChain.verify(chain);

        assertThat(result.firstBrokenIndex()).isEqualTo(2);
        assertThat(result.reason()).contains("previous hash");
    }

    @Test
    void deletedEntryIsDetected() {
        List<Link> chain = chainOf(4);
        chain.remove(2);
        VerificationResult result = HashChain.verify(chain);
        assertThat(result.firstBrokenIndex()).isEqualTo(2);
        assertThat(result.reason()).contains("missing");
    }
}

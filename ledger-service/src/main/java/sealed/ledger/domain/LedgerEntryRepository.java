package sealed.ledger.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface LedgerEntryRepository extends JpaRepository<LedgerEntry, Long> {

    Optional<LedgerEntry> findByEventId(UUID eventId);

    Optional<LedgerEntry> findTopByOrderByEntryIndexDesc();

    List<LedgerEntry> findAllByOrderByEntryIndexAsc();

    List<LedgerEntry> findByEvidenceIdOrderByEntryIndexAsc(String evidenceId);
}

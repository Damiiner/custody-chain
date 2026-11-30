package sealed.evidence.domain;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CustodyTransferRepository extends JpaRepository<CustodyTransfer, UUID> {
    List<CustodyTransfer> findByEvidenceIdOrderByOccurredAtAsc(UUID evidenceId);
}

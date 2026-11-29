package sealed.court.domain;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SeizureOrderRepository extends JpaRepository<SeizureOrderEntity, String> {
}

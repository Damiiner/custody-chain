package sealed.court.service;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sealed.court.domain.OrderState;
import sealed.court.domain.SeizureOrderEntity;
import sealed.court.domain.SeizureOrderRepository;

import java.time.Clock;
import java.time.LocalDate;
import java.util.UUID;

/** Business rules of seizure orders: issue, validate (expiry, revocation), revoke. */
@Service
public class SeizureOrderService {

    private final SeizureOrderRepository repository;
    private final Clock clock;

    public SeizureOrderService(SeizureOrderRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional
    public SeizureOrderEntity issue(String issuer, String caseNumber, LocalDate validFrom, LocalDate validUntil) {
        if (validUntil.isBefore(validFrom)) {
            throw new IllegalArgumentException("validUntil must not be before validFrom");
        }
        String orderId = "ORD-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        return repository.save(new SeizureOrderEntity(orderId, issuer, caseNumber, validFrom, validUntil, clock.instant()));
    }

    /**
     * Returns the order when it is ACTIVE and covers today.
     *
     * @throws OrderNotFoundException unknown id
     * @throws OrderRevokedException  the order was revoked
     * @throws OrderExpiredException  today is outside [validFrom, validUntil]
     */
    @Transactional(readOnly = true)
    public SeizureOrderEntity validate(String orderId) {
        SeizureOrderEntity order = find(orderId);
        if (order.getStatus() == OrderState.REVOKED) {
            throw new OrderRevokedException(orderId, "Order " + orderId + " was revoked");
        }
        LocalDate today = LocalDate.now(clock);
        if (!order.coversDate(today)) {
            throw new OrderExpiredException(orderId, "Order " + orderId + " is valid from "
                    + order.getValidFrom() + " to " + order.getValidUntil() + ", not on " + today);
        }
        return order;
    }

    @Transactional
    public SeizureOrderEntity revoke(String orderId, String reason) {
        SeizureOrderEntity order = find(orderId);
        if (order.getStatus() == OrderState.REVOKED) {
            throw new OrderRevokedException(orderId, "Order " + orderId + " is already revoked");
        }
        order.revoke(reason);
        return repository.save(order);
    }

    private SeizureOrderEntity find(String orderId) {
        return repository.findById(orderId)
                .orElseThrow(() -> new OrderNotFoundException(orderId, "Order " + orderId + " does not exist"));
    }
}

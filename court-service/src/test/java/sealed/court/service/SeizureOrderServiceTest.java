package sealed.court.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import sealed.court.domain.OrderState;
import sealed.court.domain.SeizureOrderEntity;
import sealed.court.domain.SeizureOrderRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Unit tests (P1): expiry and revocation rules. */
class SeizureOrderServiceTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-28T10:00:00Z"), ZoneOffset.UTC);
    private SeizureOrderRepository repository;
    private SeizureOrderService service;

    @BeforeEach
    void setUp() {
        repository = mock(SeizureOrderRepository.class);
        when(repository.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        service = new SeizureOrderService(repository, clock);
    }

    private SeizureOrderEntity order(LocalDate from, LocalDate until) {
        SeizureOrderEntity order = new SeizureOrderEntity("ORD-1", "Judge Ade", "CASE-42", from, until, clock.instant());
        when(repository.findById("ORD-1")).thenReturn(Optional.of(order));
        return order;
    }

    @Test
    void activeOrderCoveringTodayIsValid() {
        order(TODAY.minusDays(1), TODAY.plusDays(5));
        assertThat(service.validate("ORD-1").getOrderId()).isEqualTo("ORD-1");
    }

    @Test
    void lastDayIsStillValid() {
        order(TODAY.minusDays(10), TODAY);
        assertThat(service.validate("ORD-1").getStatus()).isEqualTo(OrderState.ACTIVE);
    }

    @Test
    void orderPastValidUntilIsExpired() {
        order(TODAY.minusDays(10), TODAY.minusDays(1));
        assertThatThrownBy(() -> service.validate("ORD-1"))
                .isInstanceOf(OrderExpiredException.class)
                .extracting(e -> ((OrderFaultException) e).faultCode()).isEqualTo("ORDER_EXPIRED");
    }

    @Test
    void orderNotYetValidIsRefused() {
        order(TODAY.plusDays(1), TODAY.plusDays(5));
        assertThatThrownBy(() -> service.validate("ORD-1")).isInstanceOf(OrderExpiredException.class);
    }

    @Test
    void revokedOrderIsRefusedEvenWhenInPeriod() {
        SeizureOrderEntity order = order(TODAY.minusDays(1), TODAY.plusDays(5));
        order.revoke("issued by mistake");
        assertThatThrownBy(() -> service.validate("ORD-1")).isInstanceOf(OrderRevokedException.class);
    }

    @Test
    void unknownOrderIsNotFound() {
        when(repository.findById("NOPE")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.validate("NOPE"))
                .isInstanceOf(OrderNotFoundException.class)
                .hasMessageContaining("NOPE");
    }

    @Test
    void revokeChangesStatusAndCannotBeRepeated() {
        order(TODAY.minusDays(1), TODAY.plusDays(5));
        assertThat(service.revoke("ORD-1", "appeal").getStatus()).isEqualTo(OrderState.REVOKED);
        assertThatThrownBy(() -> service.revoke("ORD-1", "again")).isInstanceOf(OrderRevokedException.class);
    }

    @Test
    void issueRefusesInvertedPeriod() {
        assertThatThrownBy(() -> service.issue("Judge", "CASE", TODAY, TODAY.minusDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void issueCreatesActiveOrderWithId() {
        SeizureOrderEntity order = service.issue("Judge", "CASE-7", TODAY, TODAY.plusDays(30));
        assertThat(order.getOrderId()).startsWith("ORD-");
        assertThat(order.getStatus()).isEqualTo(OrderState.ACTIVE);
    }
}

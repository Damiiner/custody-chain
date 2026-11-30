package sealed.orchestrator.publisher;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.amqp.AmqpConnectException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessagePostProcessor;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.core.RabbitOperations;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.context.TestPropertySource;

import java.net.ConnectException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest
@TestPropertySource(properties = {
        "resilience4j.retry.instances.publisher.wait-duration=10ms"
})
class AdmissionEventPublisherTest {

    @MockBean
    private RabbitTemplate rabbitTemplate;

    @Autowired
    private AdmissionEventPublisher publisher;

    @Test
    @SuppressWarnings("unchecked")
    void publishesPersistentJsonEventAndWaitsForBrokerConfirm() {
        UUID evidenceId = UUID.randomUUID();
        RabbitOperations ops = mock(RabbitOperations.class);
        when(ops.waitForConfirms(AdmissionEventPublisher.CONFIRM_TIMEOUT_MS)).thenReturn(true);
        when(rabbitTemplate.invoke(any(RabbitOperations.OperationsCallback.class)))
                .thenAnswer(inv -> {
                    RabbitOperations.OperationsCallback<Boolean> cb = inv.getArgument(0);
                    return cb.doInRabbit(ops);
                });

        UUID eventId = publisher.publishAdmissionCompleted(evidenceId, Map.of("orderId", "ORD-42"));

        ArgumentCaptor<AdmissionEvent> eventCaptor = ArgumentCaptor.forClass(AdmissionEvent.class);
        ArgumentCaptor<MessagePostProcessor> mppCaptor = ArgumentCaptor.forClass(MessagePostProcessor.class);
        verify(ops).convertAndSend(
                eq(RabbitTopologyConfig.EXCHANGE_NAME),
                eq(RabbitTopologyConfig.ADMISSION_COMPLETED_KEY),
                eventCaptor.capture(),
                mppCaptor.capture());
        verify(ops).waitForConfirms(AdmissionEventPublisher.CONFIRM_TIMEOUT_MS);

        AdmissionEvent sent = eventCaptor.getValue();
        assertThat(sent.eventId()).isEqualTo(eventId);
        assertThat(sent.type()).isEqualTo("admission.completed");
        assertThat(sent.evidenceId()).isEqualTo(evidenceId);
        assertThat(Instant.parse(sent.occurredAt())).isNotNull();
        assertThat(sent.payload()).containsEntry("orderId", "ORD-42");

        Message processed = mppCaptor.getValue().postProcessMessage(new Message(new byte[0], new MessageProperties()));
        assertThat(processed.getMessageProperties().getDeliveryMode()).isEqualTo(MessageDeliveryMode.PERSISTENT);
        assertThat(processed.getMessageProperties().getMessageId()).isEqualTo(eventId.toString());
    }

    @Test
    @SuppressWarnings("unchecked")
    void retriesOnTransientBrokerFailureAndSucceeds() {
        UUID evidenceId = UUID.randomUUID();
        when(rabbitTemplate.invoke(any(RabbitOperations.OperationsCallback.class)))
                .thenThrow(new AmqpConnectException(new ConnectException("broker down")))
                .thenReturn(true);

        UUID eventId = publisher.publishAdmissionCompleted(evidenceId, Map.of("orderId", "ORD-42"));

        assertThat(eventId).isNotNull();
        verify(rabbitTemplate, times(2)).invoke(any(RabbitOperations.OperationsCallback.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void throwsBrokerUnavailableAfterThreeUnconfirmedAttempts() {
        UUID evidenceId = UUID.randomUUID();
        when(rabbitTemplate.invoke(any(RabbitOperations.OperationsCallback.class))).thenReturn(false);

        assertThatThrownBy(() -> publisher.publishAdmissionCompleted(evidenceId, Map.of("orderId", "ORD-42")))
                .isInstanceOf(BrokerUnavailableException.class)
                .satisfies(e -> assertThat(((BrokerUnavailableException) e).status().value()).isEqualTo(503));

        verify(rabbitTemplate, times(3)).invoke(any(RabbitOperations.OperationsCallback.class));
    }
}

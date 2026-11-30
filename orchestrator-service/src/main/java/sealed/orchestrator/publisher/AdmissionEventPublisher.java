package sealed.orchestrator.publisher;

import io.github.resilience4j.retry.annotation.Retry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpTimeoutException;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@Component
public class AdmissionEventPublisher {

    public static final long CONFIRM_TIMEOUT_MS = 5_000L;
    private static final Logger log = LoggerFactory.getLogger(AdmissionEventPublisher.class);

    private final RabbitTemplate rabbitTemplate;

    public AdmissionEventPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @Retry(name = "publisher", fallbackMethod = "publishFallback")
    public UUID publishAdmissionCompleted(UUID evidenceId, Map<String, Object> payload) {
        UUID eventId = UUID.randomUUID();
        AdmissionEvent event = new AdmissionEvent(
                eventId,
                RabbitTopologyConfig.ADMISSION_COMPLETED_KEY,
                evidenceId,
                Instant.now().toString(),
                payload
        );

        Boolean confirmed = rabbitTemplate.invoke(ops -> {
            ops.convertAndSend(
                    RabbitTopologyConfig.EXCHANGE_NAME,
                    RabbitTopologyConfig.ADMISSION_COMPLETED_KEY,
                    event,
                    message -> {
                        message.getMessageProperties().setDeliveryMode(MessageDeliveryMode.PERSISTENT);
                        message.getMessageProperties().setMessageId(eventId.toString());
                        return message;
                    });
            return ops.waitForConfirms(CONFIRM_TIMEOUT_MS);
        });

        if (!Boolean.TRUE.equals(confirmed)) {
            throw new AmqpTimeoutException(
                    "RabbitMQ did not confirm " + RabbitTopologyConfig.ADMISSION_COMPLETED_KEY
                            + " for evidence " + evidenceId + " within " + CONFIRM_TIMEOUT_MS + " ms");
        }

        log.info("Published {} (eventId={}) for evidence {}",
                RabbitTopologyConfig.ADMISSION_COMPLETED_KEY, eventId, evidenceId);
        return eventId;
    }

    @SuppressWarnings("unused")
    private UUID publishFallback(UUID evidenceId, Map<String, Object> payload, Throwable cause) {
        log.error("Failed to publish {} for evidence {} after retries: {}",
                RabbitTopologyConfig.ADMISSION_COMPLETED_KEY, evidenceId, cause.getMessage());
        throw new BrokerUnavailableException(
                "RabbitMQ unavailable after 3 attempts; evidence " + evidenceId + " remains PENDING", cause);
    }
}

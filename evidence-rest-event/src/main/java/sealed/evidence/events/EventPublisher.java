package sealed.evidence.events;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.stereotype.Component;
import sealed.evidence.config.RabbitConfig;

/** Publie avec confirmation du broker (5 s), 3 tentatives, attente 200 ms puis 400 ms. */
@Component
public class EventPublisher {

    private static final Logger log = LoggerFactory.getLogger(EventPublisher.class);
    private static final int MAX_ATTEMPTS = 3;
    private static final long CONFIRM_TIMEOUT_MS = 5000;

    private final RabbitTemplate rabbitTemplate;

    public EventPublisher(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    public void publish(String routingKey, UUID evidenceId, Map<String, Object> payload) {
        EventMessage event = new EventMessage(UUID.randomUUID(), routingKey, evidenceId, Instant.now(), payload);
        Exception last = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            try {
                // invoke() garde le même canal pour envoyer ET attendre la confirmation
                rabbitTemplate.invoke(ops -> {
                    ops.convertAndSend(RabbitConfig.EXCHANGE, routingKey, event);
                    ops.waitForConfirmsOrDie(CONFIRM_TIMEOUT_MS);
                    return null;
                });
                log.info("Event {} published (eventId={})", routingKey, event.eventId());
                return;
            } catch (Exception e) {
                last = e;
                log.warn("Publish attempt {}/{} failed for {}: {}", attempt, MAX_ATTEMPTS, routingKey, e.toString());
                if (attempt < MAX_ATTEMPTS) {
                    try {
                        Thread.sleep(200L << (attempt - 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw new BrokerUnavailableException("RabbitMQ did not confirm " + routingKey, last);
    }
}

package sealed.ledger.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;
import sealed.ledger.service.InvalidEventException;
import sealed.ledger.service.LedgerService;

import java.nio.charset.StandardCharsets;

/**
 * Single consumer of ledger.q (exclusive: a second instance cannot consume in parallel and reorder
 * the chain). The body is read as raw text, not converted, so the payload is hashed exactly as sent.
 */
@Component
public class LedgerEventListener {

    private static final Logger log = LoggerFactory.getLogger(LedgerEventListener.class);

    private final LedgerService ledgerService;

    public LedgerEventListener(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @RabbitListener(id = "ledger", queues = LedgerAmqpConfig.LEDGER_QUEUE, exclusive = true)
    public void onEvent(Message message) {
        String body = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            ledgerService.append(body);
        } catch (InvalidEventException e) {
            // Retrying cannot fix a malformed message: log it and acknowledge it.
            log.error("Discarded an invalid message from {} (routing key {}): {}",
                    LedgerAmqpConfig.LEDGER_QUEUE, message.getMessageProperties().getReceivedRoutingKey(), e.getMessage());
        }
        // Any other exception (database down) propagates: retried, then requeued.
    }
}

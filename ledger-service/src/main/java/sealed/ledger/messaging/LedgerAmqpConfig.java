package sealed.ledger.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.rabbit.retry.ImmediateRequeueMessageRecoverer;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Same topology as every other service (declarations are idempotent), so no event is unroutable
 * whatever the start order: durable topic exchange sealed.events, durable queue ledger.q bound with "#"
 * (every event: admission.completed and custody.transferred).
 */
@Configuration
public class LedgerAmqpConfig {

    public static final String EXCHANGE = "sealed.events";
    public static final String LEDGER_QUEUE = "ledger.q";

    @Bean
    public TopicExchange sealedEventsExchange() {
        return ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
    }

    @Bean
    public Queue ledgerQueue() {
        return QueueBuilder.durable(LEDGER_QUEUE).build();
    }

    @Bean
    public Binding ledgerBinding(Queue ledgerQueue, TopicExchange sealedEventsExchange) {
        return BindingBuilder.bind(ledgerQueue).to(sealedEventsExchange).with("#");
    }

    /**
     * After the listener retries (database down for example), the message goes back to ledger.q
     * instead of being dropped: the ledger must not lose an event.
     */
    @Bean
    public MessageRecoverer requeueAfterRetries() {
        return new ImmediateRequeueMessageRecoverer();
    }
}

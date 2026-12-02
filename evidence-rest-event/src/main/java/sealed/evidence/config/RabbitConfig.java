package sealed.evidence.config;

import org.springframework.amqp.core.*;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Topologie identique dans tous les services (déclarations idempotentes) :
 * aucun événement n'est "unroutable", quel que soit l'ordre de démarrage.
 */
@Configuration
public class RabbitConfig {

    public static final String EXCHANGE = "sealed.events";
    public static final String EVIDENCE_QUEUE = "evidence.sealed.q";
    public static final String LEDGER_QUEUE = "ledger.q";
    public static final String ADMISSION_COMPLETED = "admission.completed";
    public static final String CUSTODY_TRANSFERRED = "custody.transferred";

    @Bean
    TopicExchange sealedExchange() {
        return ExchangeBuilder.topicExchange(EXCHANGE).durable(true).build();
    }

    @Bean
    Queue evidenceSealedQueue() {
        return QueueBuilder.durable(EVIDENCE_QUEUE).build();
    }

    @Bean
    Queue ledgerQueue() {
        return QueueBuilder.durable(LEDGER_QUEUE).build();
    }

    @Bean
    Binding evidenceBinding(Queue evidenceSealedQueue, TopicExchange sealedExchange) {
        return BindingBuilder.bind(evidenceSealedQueue).to(sealedExchange).with(ADMISSION_COMPLETED);
    }

    @Bean
    Binding ledgerBinding(Queue ledgerQueue, TopicExchange sealedExchange) {
        return BindingBuilder.bind(ledgerQueue).to(sealedExchange).with("#");
    }

    @Bean
    MessageConverter jsonMessageConverter() {
        return new Jackson2JsonMessageConverter();
    }
}

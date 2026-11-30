package sealed.orchestrator.publisher;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.ExchangeBuilder;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.amqp.support.converter.Jackson2JsonMessageConverter;
import org.springframework.amqp.support.converter.MessageConverter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class RabbitTopologyConfig {

    public static final String EXCHANGE_NAME = "sealed.events";
    public static final String ADMISSION_COMPLETED_KEY = "admission.completed";
    public static final String EVIDENCE_SEALED_QUEUE = "evidence.sealed.q";
    public static final String LEDGER_QUEUE = "ledger.q";

    @Bean
    public TopicExchange sealedEventsExchange() {
        return ExchangeBuilder.topicExchange(EXCHANGE_NAME).durable(true).build();
    }

    @Bean
    public Queue evidenceSealedQueue() {
        return QueueBuilder.durable(EVIDENCE_SEALED_QUEUE).build();
    }

    @Bean
    public Queue ledgerQueue() {
        return QueueBuilder.durable(LEDGER_QUEUE).build();
    }

    @Bean
    public Binding evidenceSealedBinding(Queue evidenceSealedQueue, TopicExchange sealedEventsExchange) {
        return BindingBuilder.bind(evidenceSealedQueue)
                .to(sealedEventsExchange)
                .with(ADMISSION_COMPLETED_KEY);
    }

    @Bean
    public Binding ledgerBinding(Queue ledgerQueue, TopicExchange sealedEventsExchange) {
        return BindingBuilder.bind(ledgerQueue)
                .to(sealedEventsExchange)
                .with("#");
    }

    @Bean
    public MessageConverter rabbitMessageConverter(ObjectMapper objectMapper) {
        return new Jackson2JsonMessageConverter(objectMapper);
    }
}

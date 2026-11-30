package sealed.orchestrator.resilience;

import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import io.github.resilience4j.retry.Retry;
import io.github.resilience4j.retry.RetryRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ResilienceLoggingConfig {

    private static final Logger log = LoggerFactory.getLogger(ResilienceLoggingConfig.class);

    private final CircuitBreakerRegistry circuitBreakerRegistry;
    private final RetryRegistry retryRegistry;

    public ResilienceLoggingConfig(CircuitBreakerRegistry circuitBreakerRegistry, RetryRegistry retryRegistry) {
        this.circuitBreakerRegistry = circuitBreakerRegistry;
        this.retryRegistry = retryRegistry;
    }

    @PostConstruct
    void registerEventLoggers() {
        circuitBreakerRegistry.getAllCircuitBreakers().forEach(this::attachCircuitBreakerLogger);
        circuitBreakerRegistry.getEventPublisher()
                .onEntryAdded(event -> attachCircuitBreakerLogger(event.getAddedEntry()));

        retryRegistry.getAllRetries().forEach(this::attachRetryLogger);
        retryRegistry.getEventPublisher()
                .onEntryAdded(event -> attachRetryLogger(event.getAddedEntry()));
    }

    private void attachCircuitBreakerLogger(CircuitBreaker breaker) {
        breaker.getEventPublisher().onStateTransition(event ->
                log.warn("CircuitBreaker [{}] state transition: {}",
                        event.getCircuitBreakerName(), event.getStateTransition()));
    }

    private void attachRetryLogger(Retry retry) {
        retry.getEventPublisher().onRetry(event ->
                log.warn("Retry [{}] attempt {} after error: {}",
                        event.getName(),
                        event.getNumberOfRetryAttempts(),
                        event.getLastThrowable() != null ? event.getLastThrowable().getMessage() : "unknown"));
    }
}

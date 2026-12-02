package sealed.ledger.service;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class ClockConfig {

    /** UTC clock for the entry timestamps (replaced by a fixed clock in tests). */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }
}

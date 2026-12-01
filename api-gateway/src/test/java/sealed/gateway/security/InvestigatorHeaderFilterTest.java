package sealed.gateway.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;
import org.springframework.mock.web.server.MockServerWebExchange;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

class InvestigatorHeaderFilterTest {

    private final InvestigatorHeaderFilter filter = new InvestigatorHeaderFilter();

    private static JwtAuthenticationToken authFor(String subject) {
        Jwt jwt = Jwt.withTokenValue("t").header("alg", "HS256").subject(subject).build();
        return new JwtAuthenticationToken(jwt);
    }

    private static MockServerWebExchange requestWithForgedHeader() {
        return MockServerWebExchange.from(MockServerHttpRequest.get("/api/v1/evidence")
                .header(InvestigatorHeaderFilter.HEADER, "attacker").build());
    }

    @Test
    void forgedHeaderIsReplacedByTheTokenSubject() {
        MockServerWebExchange exchange = requestWithForgedHeader();
        AtomicReference<ServerWebExchange> seen = new AtomicReference<>();
        GatewayFilterChain chain = ex -> {
            seen.set(ex);
            return Mono.empty();
        };

        filter.filter(exchange, chain)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authFor("inv-001")))
                .block();

        assertEquals(List.of("inv-001"),
                seen.get().getRequest().getHeaders().get(InvestigatorHeaderFilter.HEADER));
    }

    @Test
    void requestWithoutAuthenticationIsRefusedAndNeverForwarded() {
        MockServerWebExchange exchange = requestWithForgedHeader();
        AtomicReference<Boolean> forwarded = new AtomicReference<>(false);
        GatewayFilterChain chain = ex -> {
            forwarded.set(true);
            return Mono.empty();
        };

        filter.filter(exchange, chain).block();

        assertFalse(forwarded.get());
        assertEquals(HttpStatus.UNAUTHORIZED, exchange.getResponse().getStatusCode());
    }

    @Test
    void authenticatedRequestIsForwardedExactlyOnce() {
        MockServerWebExchange exchange = requestWithForgedHeader();
        AtomicReference<Integer> calls = new AtomicReference<>(0);
        GatewayFilterChain chain = ex -> {
            calls.set(calls.get() + 1);
            return Mono.empty();
        };

        filter.filter(exchange, chain)
                .contextWrite(ReactiveSecurityContextHolder.withAuthentication(authFor("inv-002")))
                .block();

        assertTrue(calls.get() == 1);
    }
}
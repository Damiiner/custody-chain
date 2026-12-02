package sealed.gateway.security;

import org.springframework.cloud.gateway.filter.GatewayFilterChain;
import org.springframework.cloud.gateway.filter.GlobalFilter;
import org.springframework.core.Ordered;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpRequestDecorator;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/** Removes any client-sent X-Investigator-Id and sets it from the validated token subject. */
@Component
public class InvestigatorHeaderFilter implements GlobalFilter, Ordered {

    public static final String HEADER = "X-Investigator-Id";

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, GatewayFilterChain chain) {
        return ReactiveSecurityContextHolder.getContext()
                .mapNotNull(SecurityContext::getAuthentication)
                .filter(JwtAuthenticationToken.class::isInstance)
                .map(JwtAuthenticationToken.class::cast)
                .mapNotNull(auth -> auth.getToken().getSubject())
                .defaultIfEmpty("")
                .flatMap(subject -> {
                    if (subject.isBlank()) {
                        exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                        return exchange.getResponse().setComplete();
                    }
                    ServerHttpRequest original = exchange.getRequest();
                    // The incoming headers are read-only, so copy them into a new writable object.
                    HttpHeaders headers = new HttpHeaders();
                    headers.putAll(original.getHeaders());
                    headers.remove(HEADER);
                    headers.set(HEADER, subject);
                    ServerHttpRequest request = new ServerHttpRequestDecorator(original) {
                        @Override
                        public HttpHeaders getHeaders() {
                            return headers;
                        }
                    };
                    return chain.filter(exchange.mutate().request(request).build());
                });
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }
}
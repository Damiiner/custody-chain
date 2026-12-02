package sealed.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import sealed.gateway.security.InvestigatorHeaderFilter;
import sealed.gateway.security.TestTokens;

/**
 * Sends real requests through the gateway to a small fake backend and checks what the backend receives.
 * This is the test that would have caught the read-only headers crash.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "sealed.jwt.secret=test-secret-test-secret-test-secret-1234")
@AutoConfigureWebTestClient
class GatewayForwardingTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-1234";

    private static final AtomicReference<List<String>> RECEIVED = new AtomicReference<>();
    private static final AtomicInteger CALLS = new AtomicInteger();
    private static final HttpServer BACKEND = startBackend();

    private static HttpServer startBackend() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", exchange -> {
                CALLS.incrementAndGet();
                RECEIVED.set(exchange.getRequestHeaders().get(InvestigatorHeaderFilter.HEADER));
                byte[] body = "ok".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @DynamicPropertySource
    static void routeEvidenceToTheFakeBackend(DynamicPropertyRegistry registry) {
        registry.add("EVIDENCE_SERVICE_URL", () -> "http://127.0.0.1:" + BACKEND.getAddress().getPort());
    }

    @AfterAll
    static void stopBackend() {
        BACKEND.stop(0);
    }

    @Autowired
    WebTestClient client;

    @BeforeEach
    void reset() {
        RECEIVED.set(null);
        CALLS.set(0);
    }

    @Test
    void validTokenIsForwardedWithTheTokenSubjectInsteadOfAForgedHeader() {
        String token = TestTokens.sign(SECRET, "inv-001", Instant.now().plusSeconds(3600));

        client.get().uri("/api/v1/evidence")
                .header("Authorization", "Bearer " + token)
                .header(InvestigatorHeaderFilter.HEADER, "attacker")
                .exchange()
                .expectStatus().isOk();

        assertEquals(1, CALLS.get());
        assertEquals(List.of("inv-001"), RECEIVED.get());
    }

    @Test
    void requestWithoutTokenNeverReachesTheBackend() {
        client.get().uri("/api/v1/evidence")
                .header(InvestigatorHeaderFilter.HEADER, "attacker")
                .exchange()
                .expectStatus().isUnauthorized();

        assertEquals(0, CALLS.get());
        assertNull(RECEIVED.get());
    }
}
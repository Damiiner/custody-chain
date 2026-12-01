package sealed.gateway;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.reactive.AutoConfigureWebTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.reactive.server.WebTestClient;
import sealed.gateway.security.TestTokens;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "sealed.jwt.secret=test-secret-test-secret-test-secret-1234")
@AutoConfigureWebTestClient
class GatewaySecurityTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-1234";

    @Autowired
    WebTestClient client;

    @Test
    void healthIsPublic() {
        client.get().uri("/actuator/health").exchange().expectStatus().isOk();
    }

    @Test
    void protectedRouteWithoutTokenIs401() {
        client.get().uri("/api/v1/evidence").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void garbageTokenIs401() {
        client.get().uri("/api/v1/evidence")
                .header("Authorization", "Bearer garbage").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void expiredTokenIs401() {
        String token = TestTokens.sign(SECRET, "inv-001", Instant.now().minusSeconds(3600));
        client.get().uri("/api/v1/evidence")
                .header("Authorization", "Bearer " + token).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void tamperedSignatureIs401() {
        String token = TestTokens.sign(SECRET, "inv-001", Instant.now().plusSeconds(3600)) + "x";
        client.get().uri("/api/v1/evidence")
                .header("Authorization", "Bearer " + token).exchange().expectStatus().isUnauthorized();
    }

    @Test
    void validTokenPassesTheGateway() {
        String token = TestTokens.sign(SECRET, "inv-001", Instant.now().plusSeconds(3600));
        // No backend runs during the test, so the answer is a gateway error (500/502/503/504), never 401.
        client.get().uri("/api/v1/evidence")
                .header("Authorization", "Bearer " + token)
                .exchange()
                .expectStatus().value(status -> assertNotEquals(401, status.intValue()));
    }
}
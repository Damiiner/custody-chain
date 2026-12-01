package sealed.gateway.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

class JwtDecoderTest {

    private static final String SECRET = "test-secret-test-secret-test-secret-1234";
    private static final String OTHER_SECRET = "other-secret-other-secret-other-secret-99";

    private final ReactiveJwtDecoder decoder = new SecurityConfig().jwtDecoder(SECRET);

    @Test
    void validTokenIsAcceptedAndKeepsItsSubject() {
        String token = TestTokens.sign(SECRET, "inv-001", Instant.now().plusSeconds(3600));
        assertEquals("inv-001", decoder.decode(token).block().getSubject());
    }

    @Test
    void tokenSignedWithAnotherSecretIsRejected() {
        String token = TestTokens.sign(OTHER_SECRET, "inv-001", Instant.now().plusSeconds(3600));
        assertThrows(JwtException.class, () -> decoder.decode(token).block());
    }

    @Test
    void expiredTokenIsRejected() {
        String token = TestTokens.sign(SECRET, "inv-001", Instant.now().minusSeconds(3600));
        assertThrows(JwtException.class, () -> decoder.decode(token).block());
    }

    @Test
    void garbageIsRejected() {
        assertThrows(JwtException.class, () -> decoder.decode("garbage").block());
    }

    @Test
    void shortSecretIsRefusedAtStartup() {
        assertThrows(IllegalStateException.class, () -> new SecurityConfig().jwtDecoder("short"));
    }

    @Test
    void placeholderSecretIsRefusedAtStartup() {
        assertThrows(IllegalStateException.class,
                () -> new SecurityConfig().jwtDecoder("change-me-with-at-least-32-bytes"));
    }
}
package io.lolance.exchange.infrastructure.security;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Round-trip proof that the JWT JSON serializer on the classpath
 * (jjwt-gson, Phase 7) actually serializes and parses tokens.
 */
class JwtServiceTest {

    private final JwtService jwtService = new JwtService(
            "test-secret-test-secret-test-secret-32", "test-issuer", 3600);

    @Test
    void generateAndParseRoundTrip() {
        UUID playerId = UUID.randomUUID();
        String token = jwtService.generate(playerId, "a@b.c", "PLAYER");

        assertNotNull(token);
        var claims = jwtService.parse(token);
        assertEquals(playerId.toString(), claims.getSubject());
        assertEquals("a@b.c", claims.get("email", String.class));
        assertEquals("PLAYER", claims.get("kind", String.class));
        assertEquals("test-issuer", claims.getIssuer());
    }
}

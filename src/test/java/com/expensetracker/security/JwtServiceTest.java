package com.expensetracker.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.jsonwebtoken.Claims;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

    private static final String SECRET = "test-secret-key-that-is-definitely-longer-than-32-bytes-0123456789";
    private static final long ONE_HOUR_MS = 3_600_000L;

    private final JwtService jwtService = new JwtService(SECRET, ONE_HOUR_MS);

    @Test
    void validTokenRoundTrips() {
        String token = jwtService.generateToken(42L, "alice", "USER");

        Optional<Claims> claims = jwtService.parseClaims(token);

        assertTrue(claims.isPresent());
        assertEquals("alice", claims.get().getSubject());
        assertEquals(42L, jwtService.getUserId(claims.get()));
        assertEquals("USER", claims.get().get(JwtService.CLAIM_ROLE, String.class));
        assertTrue(claims.get().getExpiration().after(claims.get().getIssuedAt()));
        assertEquals(3600L, jwtService.getExpirationSeconds());
    }

    @Test
    void tamperedPayloadIsRejected() {
        String token = jwtService.generateToken(42L, "alice", "USER");
        String[] parts = token.split("\\.");
        String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
        String forgedPayload = payload.replace("\"USER\"", "\"ADMIN\"");
        assertTrue(forgedPayload.contains("ADMIN"));

        String forged = parts[0] + "."
                + Base64.getUrlEncoder().withoutPadding().encodeToString(forgedPayload.getBytes(StandardCharsets.UTF_8))
                + "." + parts[2];

        assertFalse(jwtService.isTokenValid(forged));
    }

    @Test
    void tokenSignedWithDifferentKeyIsRejected() {
        JwtService attacker = new JwtService("another-secret-key-also-longer-than-32-bytes-abcdefghij", ONE_HOUR_MS);
        String token = attacker.generateToken(42L, "alice", "ADMIN");

        assertFalse(jwtService.isTokenValid(token));
    }

    @Test
    void expiredTokenIsRejected() {
        Clock twoHoursAgo = Clock.fixed(Instant.now().minus(Duration.ofHours(2)), ZoneOffset.UTC);
        JwtService pastIssuer = new JwtService(SECRET, ONE_HOUR_MS, twoHoursAgo);
        String expired = pastIssuer.generateToken(42L, "alice", "USER"); // exp = one hour ago

        assertFalse(jwtService.isTokenValid(expired));
    }

    @Test
    void garbageAndEmptyTokensAreRejected() {
        assertFalse(jwtService.isTokenValid(null));
        assertFalse(jwtService.isTokenValid(""));
        assertFalse(jwtService.isTokenValid("not.a.jwt"));
    }

    @Test
    void shortSecretFailsFast() {
        assertThrows(IllegalStateException.class, () -> new JwtService("too-short", ONE_HOUR_MS));
    }
}

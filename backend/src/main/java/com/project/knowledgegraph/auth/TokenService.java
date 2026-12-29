package com.project.knowledgegraph.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;
import java.util.Set;

/** Issues and verifies stateless tokens: {@code base64url(userId|role|expiry).base64url(HMAC-SHA256)}. */
@Service
public class TokenService {

    private static final Logger log = LoggerFactory.getLogger(TokenService.class);
    private static final int MIN_SECRET_BYTES = 32;

    private final byte[] secret;
    private final Duration ttl;

    public TokenService(
            @Value("${edugraph.auth.token-secret:}") String configuredSecret,
            @Value("${edugraph.auth.token-ttl:12h}") Duration ttl,
            @Value("${edugraph.auth.demo-mode:false}") boolean demoMode) {
        this.ttl = ttl;
        if (configuredSecret.isBlank()) {
            if (!demoMode) {
                throw new IllegalStateException("EDUGRAPH_AUTH_TOKEN_SECRET must be set when demo mode is off");
            }
            this.secret = new byte[MIN_SECRET_BYTES];
            new SecureRandom().nextBytes(this.secret);
            log.info("No auth token secret configured; using a random one, so tokens expire on restart");
        } else {
            this.secret = configuredSecret.getBytes(StandardCharsets.UTF_8);
            if (this.secret.length < MIN_SECRET_BYTES) {
                throw new IllegalStateException("EDUGRAPH_AUTH_TOKEN_SECRET must be at least 32 bytes long");
            }
        }
    }

    public Duration ttl() {
        return ttl;
    }

    public String issue(String userId, Role role) {
        return issue(userId, role, Instant.now().plus(ttl));
    }

    String issue(String userId, Role role, Instant expiresAt) {
        String payload = userId + "|" + role + "|" + expiresAt.getEpochSecond();
        String body = encode(payload.getBytes(StandardCharsets.UTF_8));
        return body + "." + encode(sign(body));
    }

    /** Returns the principal, or empty if the token is malformed, tampered with, or expired. */
    public Optional<AuthPrincipal> verify(String token) {
        String[] parts = token.split("\\.", -1);
        if (parts.length != 2) return Optional.empty();
        try {
            if (!MessageDigest.isEqual(sign(parts[0]), Base64.getUrlDecoder().decode(parts[1]))) {
                return Optional.empty();
            }
            String[] claims = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8).split("\\|", -1);
            if (claims.length != 3 || Instant.now().getEpochSecond() >= Long.parseLong(claims[2])) {
                return Optional.empty();
            }
            return Optional.of(new AuthPrincipal(claims[0], Set.of(Role.valueOf(claims[1]))));
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
    }

    private byte[] sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret, "HmacSHA256"));
            return mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}

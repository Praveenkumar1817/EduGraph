package com.project.knowledgegraph.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/** Lets the holder of the issuer key mint tokens. Disabled until an issuer key is configured. */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final TokenService tokenService;
    private final String issuerKey;

    public AuthController(TokenService tokenService, @Value("${edugraph.auth.issuer-key:}") String issuerKey) {
        this.tokenService = tokenService;
        this.issuerKey = issuerKey;
    }

    public record TokenRequest(String userId, String role) {}

    @PostMapping("/token")
    public Map<String, Object> issueToken(
            @RequestHeader(value = "X-Issuer-Key", required = false) String key,
            @RequestBody TokenRequest body) {
        if (issuerKey.isBlank() || key == null || !MessageDigest.isEqual(
                key.getBytes(StandardCharsets.UTF_8), issuerKey.getBytes(StandardCharsets.UTF_8))) {
            throw new AuthException(HttpStatus.FORBIDDEN, "Token issuing is disabled or the issuer key is wrong");
        }
        if (!PrincipalResolver.isValidUserId(body.userId()) || body.role() == null) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "userId and role are required");
        }
        Role role = PrincipalResolver.parseRole(body.role());
        return Map.of(
                "token", tokenService.issue(body.userId(), role),
                "userId", body.userId(),
                "role", role,
                "expiresInSeconds", tokenService.ttl().toSeconds());
    }

    @ExceptionHandler(AuthException.class)
    ResponseEntity<Map<String, Object>> handle(AuthException e) {
        return ResponseEntity.status(e.status()).body(Map.of("status", e.status().value(), "error", e.getMessage()));
    }
}

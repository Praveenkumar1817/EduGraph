package com.project.knowledgegraph.auth;

import com.project.knowledgegraph.learning.service.GraphMetricsService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Establishes who is calling.
 *
 * <ul>
 *   <li>A Bearer token is always authoritative; an invalid one is rejected, never downgraded to demo access.</li>
 *   <li>Demo mode, which has to be enabled in the configuration, also accepts self-declared {@code X-User-Id}/{@code X-User-Role} headers, and treats
 *       {@code default-user} as both student and faculty. That separates users but does not authenticate them.</li>
 *   <li>With demo mode off, a token is required.</li>
 * </ul>
 */
@Component
public class PrincipalResolver {

    public static final String USER_HEADER = "X-User-Id";
    public static final String ROLE_HEADER = "X-User-Role";

    private static final String BEARER = "Bearer ";
    private static final Pattern USER_ID = Pattern.compile("[A-Za-z0-9._@-]{1,64}");

    private final TokenService tokenService;
    private final boolean demoMode;

    public PrincipalResolver(TokenService tokenService, @Value("${edugraph.auth.demo-mode:false}") boolean demoMode) {
        this.tokenService = tokenService;
        this.demoMode = demoMode;
    }

    /**
     * The caller of an endpoint that is open to everyone but shows more to a known user. Whoever cannot be identified
     * is anonymous here, not rejected.
     */
    public Optional<String> identify(HttpServletRequest request) {
        try {
            return Optional.of(resolve(request).userId());
        } catch (AuthException e) {
            return Optional.empty();
        }
    }

    AuthPrincipal resolve(HttpServletRequest request) {
        String claimedUser = trimToNull(request.getHeader(USER_HEADER));
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);

        if (authorization != null) {
            if (!authorization.regionMatches(true, 0, BEARER, 0, BEARER.length())) {
                throw new AuthException(HttpStatus.UNAUTHORIZED, "Expected a Bearer token");
            }
            AuthPrincipal principal = tokenService.verify(authorization.substring(BEARER.length()).trim())
                    .orElseThrow(() -> new AuthException(HttpStatus.UNAUTHORIZED, "Invalid or expired token"));
            if (claimedUser != null && !claimedUser.equals(principal.userId())) {
                throw new AuthException(HttpStatus.FORBIDDEN, USER_HEADER + " does not match the token");
            }
            return principal;
        }

        if (!demoMode) {
            throw new AuthException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }

        String userId = claimedUser == null ? GraphMetricsService.DEFAULT_USER_ID : claimedUser;
        if (!isValidUserId(userId)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "Invalid " + USER_HEADER);
        }
        String claimedRole = trimToNull(request.getHeader(ROLE_HEADER));
        if (claimedRole != null) {
            return new AuthPrincipal(userId, Set.of(parseRole(claimedRole)), claimedUser == null);
        }
        return new AuthPrincipal(userId, GraphMetricsService.DEFAULT_USER_ID.equals(userId)
                ? EnumSet.allOf(Role.class)
                : Set.of(Role.STUDENT), claimedUser == null);
    }

    static boolean isValidUserId(String userId) {
        return userId != null && USER_ID.matcher(userId).matches();
    }

    static Role parseRole(String value) {
        try {
            return Role.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "Unknown role");
        }
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}

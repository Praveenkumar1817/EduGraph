package com.project.knowledgegraph.auth;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/** The user a guarded request acts for. */
@Component
public class CurrentUser {

    public String id() {
        return principal().userId();
    }

    /**
     * Checks a client-supplied user id against the principal instead of trusting it. Only a demo-mode request that
     * identified itself in no other way may still name its user here.
     */
    public String id(String requestedUserId) {
        AuthPrincipal principal = principal();
        if (requestedUserId == null || requestedUserId.isBlank()) return principal.userId();
        String requested = requestedUserId.trim();
        if (requested.equals(principal.userId())) return requested;
        if (!principal.anonymous()) {
            throw new AuthException(HttpStatus.FORBIDDEN, "userId does not match the authenticated user");
        }
        if (!PrincipalResolver.isValidUserId(requested)) {
            throw new AuthException(HttpStatus.BAD_REQUEST, "Invalid userId");
        }
        return requested;
    }

    /** Rejects access to something that belongs to another user. */
    public static void requireOwner(String ownerId, String userId) {
        if (!userId.equals(ownerId)) {
            throw new AuthException(HttpStatus.FORBIDDEN, "This belongs to another user");
        }
    }

    private static AuthPrincipal principal() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        Object principal = request == null ? null
                : request.getAttribute(AuthPrincipal.REQUEST_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (principal instanceof AuthPrincipal p) return p;
        throw new AuthException(HttpStatus.UNAUTHORIZED, "Authentication required");
    }
}

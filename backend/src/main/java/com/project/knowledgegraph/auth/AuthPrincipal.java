package com.project.knowledgegraph.auth;

import java.util.Set;

/**
 * The caller of a guarded route, as established by {@link RoleGuardInterceptor}.
 *
 * @param anonymous true for a demo-mode request that carried neither a token nor an identity header
 */
public record AuthPrincipal(String userId, Set<Role> roles, boolean anonymous) {

    /** A principal established by a token or a demo identity header. */
    public AuthPrincipal(String userId, Set<Role> roles) {
        this(userId, roles, false);
    }

    /** Request attribute under which the guard publishes the principal. */
    public static final String REQUEST_ATTRIBUTE = AuthPrincipal.class.getName();
}

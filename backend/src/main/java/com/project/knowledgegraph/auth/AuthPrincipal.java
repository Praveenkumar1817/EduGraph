package com.project.knowledgegraph.auth;

import java.util.Set;

/** The caller of a guarded route, as established by {@link RoleGuardInterceptor}. */
public record AuthPrincipal(String userId, Set<Role> roles) {

    /** Request attribute under which the guard publishes the principal. */
    public static final String REQUEST_ATTRIBUTE = AuthPrincipal.class.getName();
}

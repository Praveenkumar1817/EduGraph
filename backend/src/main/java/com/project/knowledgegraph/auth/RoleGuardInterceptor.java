package com.project.knowledgegraph.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.cors.CorsUtils;
import org.springframework.web.servlet.HandlerInterceptor;

import java.io.IOException;
import java.util.Map;

/** Admits a request only if it has a principal and that principal holds the role required by the route, if any. */
class RoleGuardInterceptor implements HandlerInterceptor {

    private final PrincipalResolver principalResolver;
    private final ObjectMapper objectMapper;
    private final Role requiredRole;

    /** @param requiredRole null to admit every role */
    RoleGuardInterceptor(PrincipalResolver principalResolver, ObjectMapper objectMapper, Role requiredRole) {
        this.principalResolver = principalResolver;
        this.objectMapper = objectMapper;
        this.requiredRole = requiredRole;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws IOException {
        if (CorsUtils.isPreFlightRequest(request)) return true; // browsers send preflights without credentials
        try {
            AuthPrincipal principal = principalResolver.resolve(request);
            if (requiredRole != null && !principal.roles().contains(requiredRole)) {
                throw new AuthException(HttpStatus.FORBIDDEN, "Requires role " + requiredRole);
            }
            request.setAttribute(AuthPrincipal.REQUEST_ATTRIBUTE, principal);
            return true;
        } catch (AuthException e) {
            response.setStatus(e.status().value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            objectMapper.writeValue(response.getOutputStream(),
                    Map.of("status", e.status().value(), "error", e.getMessage()));
            return false;
        }
    }
}

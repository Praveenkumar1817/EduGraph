package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.auth.AuthPrincipal;
import com.project.knowledgegraph.intelligence.repository.AppUserRepository;
import com.project.knowledgegraph.learning.service.GraphMetricsService;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;

/**
 * Resolves and ensures persistent user identity for multi-user isolation
 * while preserving backward compatibility with default-user.
 */
@Service
public class UserContextResolver {

    private final AppUserRepository userRepository;

    public UserContextResolver(AppUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    /** The principal established by the route guard wins; the header is only used outside guarded requests. */
    public String resolveUserId(String headerOrParamUserId) {
        String uid = guardedUserId();
        if (uid == null) {
            uid = (headerOrParamUserId == null || headerOrParamUserId.isBlank())
                    ? GraphMetricsService.DEFAULT_USER_ID
                    : headerOrParamUserId.trim();
        }
        if (!userRepository.existsById(uid)) {
            userRepository.insertStudentIfAbsent(uid,
                    uid.equals(GraphMetricsService.DEFAULT_USER_ID) ? "Default Student" : uid);
        }
        return uid;
    }

    private static String guardedUserId() {
        RequestAttributes request = RequestContextHolder.getRequestAttributes();
        Object principal = request == null ? null
                : request.getAttribute(AuthPrincipal.REQUEST_ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        return principal instanceof AuthPrincipal p ? p.userId() : null;
    }
}

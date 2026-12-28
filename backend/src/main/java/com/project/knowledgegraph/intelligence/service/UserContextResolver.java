package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.domain.AppUser;
import com.project.knowledgegraph.intelligence.repository.AppUserRepository;
import com.project.knowledgegraph.learning.service.GraphMetricsService;
import org.springframework.stereotype.Service;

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

    public String resolveUserId(String headerOrParamUserId) {
        String uid = (headerOrParamUserId == null || headerOrParamUserId.isBlank())
                ? GraphMetricsService.DEFAULT_USER_ID
                : headerOrParamUserId.trim();
        userRepository.findById(uid).orElseGet(() -> {
            AppUser u = new AppUser();
            u.setId(uid);
            u.setUsername(uid);
            u.setDisplayName(uid.equals(GraphMetricsService.DEFAULT_USER_ID) ? "Default Student" : uid);
            u.setRole("STUDENT");
            return userRepository.save(u);
        });
        return uid;
    }
}

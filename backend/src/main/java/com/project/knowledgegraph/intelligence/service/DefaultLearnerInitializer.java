package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.repository.AppUserRepository;
import com.project.knowledgegraph.learning.service.GraphMetricsService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Automatically ensures the single local learner profile ("default-user") exists
 * on startup without requiring registration or login.
 */
@Component
public class DefaultLearnerInitializer {

    private static final Logger log = LoggerFactory.getLogger(DefaultLearnerInitializer.class);

    private final AppUserRepository userRepository;

    public DefaultLearnerInitializer(AppUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void ensureDefaultLearnerProfile() {
        try {
            userRepository.insertStudentIfAbsent(GraphMetricsService.DEFAULT_USER_ID, "Default Student");
        } catch (Exception ex) {
            log.warn("Could not initialize default learner profile on startup: {}", ex.getMessage());
        }
    }
}

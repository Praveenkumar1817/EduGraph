package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.repository.AppUserRepository;
import com.project.knowledgegraph.learning.service.GraphMetricsService;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

class DefaultLearnerInitializerTest {

    @Test
    void initializesSingleDefaultStudentProfileOnStartup() {
        AppUserRepository repo = Mockito.mock(AppUserRepository.class);
        DefaultLearnerInitializer initializer = new DefaultLearnerInitializer(repo);

        initializer.ensureDefaultLearnerProfile();

        verify(repo).insertStudentIfAbsent(GraphMetricsService.DEFAULT_USER_ID, "Default Student");
    }

    @Test
    void swallowsStartupInitFailureWithoutCrashingBoot() {
        AppUserRepository repo = Mockito.mock(AppUserRepository.class);
        doThrow(new RuntimeException("DB unavailable")).when(repo)
                .insertStudentIfAbsent(GraphMetricsService.DEFAULT_USER_ID, "Default Student");

        DefaultLearnerInitializer initializer = new DefaultLearnerInitializer(repo);
        assertDoesNotThrow(initializer::ensureDefaultLearnerProfile);
    }
}

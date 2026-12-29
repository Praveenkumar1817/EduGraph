package com.project.knowledgegraph.api;

import com.project.knowledgegraph.auth.*;
import com.project.knowledgegraph.intelligence.service.*;
import com.project.knowledgegraph.learning.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@TestPropertySource(properties = {
        "edugraph.auth.demo-mode=false", "edugraph.auth.token-secret=unit-test-secret-that-is-32-bytes-long!"})
class GuardedApiWithoutDemoModeTest extends GuardedApiTestBase {

    @Test
    void learningApiRequiresAToken() throws Exception {
        mvc.perform(get("/api/learning/diagnose")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/learning/diagnose?userId=bob")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/learning/diagnose").header("X-User-Id", "bob")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/learning/diagnose").header("Authorization", bearer("bob", Role.STUDENT))).andExpect(status().isOk());
        mvc.perform(get("/api/learning/diagnose").header("Authorization", bearer("prof", Role.FACULTY))).andExpect(status().isOk());
        verify(gapDiagnosisService).diagnoseTopGaps("bob");
    }
}

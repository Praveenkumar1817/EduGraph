package com.project.knowledgegraph.placement.controller;

import com.project.knowledgegraph.auth.*;
import com.project.knowledgegraph.common.*;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.dto.PlacementViews.*;
import com.project.knowledgegraph.placement.service.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The placement endpoints with real authentication, route guards and error mapping */
@WebMvcTest
@ContextConfiguration(classes = PlacementControllerSecurityTest.App.class)
@TestPropertySource(properties = {
        "edugraph.auth.demo-mode=false", "edugraph.auth.token-secret=unit-test-secret-that-is-32-bytes-long!"})
class PlacementControllerSecurityTest {

    private static final String API = "/api/placement";
    private static final UUID ID = UUID.randomUUID();

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({PlacementController.class, ApiExceptionHandler.class, AuthConfig.class, PrincipalResolver.class, TokenService.class, CurrentUser.class})
    static class App {}

    @Autowired MockMvc mvc;
    @Autowired TokenService tokens;
    @MockBean OpportunityService opportunities;
    @MockBean AdaptiveInterviewService interviews;
    @MockBean PreparationPlanService plans;
    @MockBean ProjectService projects;
    @MockBean PlacementAnalyticsService analytics;
    @MockBean StudyMaterialService material;

    private MockHttpServletRequestBuilder as(String user, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + tokens.issue(user, Role.STUDENT));
    }

    private static MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder request, String body) {
        return request.contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static List<MockHttpServletRequestBuilder> everyEndpoint() {
        String job = API + "/opportunities/" + ID, interview = API + "/interviews/" + ID, project = API + "/projects/" + ID;
        return List.of(get(API + "/opportunities"), json(post(API + "/opportunities"), "{}"), get(job), json(put(job), "{}"), delete(job), post(job + "/analyse"), get(job + "/material"), post(job + "/material"), get(job + "/requirements"),
                get(job + "/competencies"), get(job + "/readiness"), get(job + "/analytics"), get(job + "/plan"), post(job + "/plan/generate"), post(job + "/plan/study-goal"), json(post(job + "/interviews"), "{}"),
                get(job + "/interviews"), get(interview), json(post(interview + "/answer"), "{}"), post(interview + "/continue"), json(post(interview + "/run"), "{}"), post(interview + "/complete"),
                get(interview + "/evaluation"), post(API + "/activities/" + ID + "/complete"), get(API + "/competencies/java/evidence"), get(API + "/analytics"), get(API + "/projects"),
                json(post(API + "/projects"), "{}"), json(put(project), "{}"), delete(project), multipart(project + "/document").file("file", new byte[]{1}));
    }

    @Test
    void everyEndpointNeedsAStudent() throws Exception {
        for (MockHttpServletRequestBuilder request : everyEndpoint()) {
            mvc.perform(request).andExpect(status().isUnauthorized());
            mvc.perform(request.header("Authorization", "Bearer " + tokens.issue("prof", Role.FACULTY))).andExpect(status().isForbidden());
        }
        verifyNoInteractions(opportunities, interviews, plans, projects, analytics, material);
    }

    @Test
    void everyEndpointExistsForAStudent() throws Exception {
        for (MockHttpServletRequestBuilder request : everyEndpoint()) mvc.perform(as("ann", request)).andExpect(status().is2xxSuccessful());
    }

    @Test
    void theUserIsTheOneOfTheTokenWhateverTheRequestClaims() throws Exception {
        mvc.perform(as("bob", get(API + "/opportunities?userId=ann"))).andExpect(status().isOk());
        verify(opportunities).list("bob");
        mvc.perform(as("bob", json(post(API + "/opportunities/" + ID + "/interviews"), "{\"mode\":\"DSA\",\"userId\":\"ann\"}"))).andExpect(status().isCreated());
        verify(interviews).start("bob", ID, new StartInterview(InterviewMode.DSA, null, null, null, null));
        mvc.perform(as("bob", get(API + "/opportunities")).header("X-User-Id", "ann")).andExpect(status().isForbidden());
        verify(opportunities, never()).list("ann");
    }

    @Test
    void failuresKeepTheirStatusAndMessage() throws Exception {
        when(interviews.answer(any(), eq(ID), any())).thenThrow(new IllegalArgumentException("answer is required")).thenAnswer(c -> { CurrentUser.requireOwner("ann", "bob"); return null; })
                .thenThrow(new ResourceNotFoundException("none")).thenThrow(new ConflictException("answered")).thenThrow(new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "later"));
        for (int expected : new int[]{400, 403, 404, 409, 503}) {
            mvc.perform(as("ann", json(post(API + "/interviews/" + ID + "/answer"), "{}"))).andExpect(status().is(expected)).andExpect(jsonPath("$.error").isString());
        }
        mvc.perform(as("ann", get(API + "/interviews/not-a-uuid"))).andExpect(status().isBadRequest());
        mvc.perform(as("ann", json(post(API + "/opportunities/" + ID + "/interviews"), "{\"mode\":\"KARAOKE\"}"))).andExpect(status().isBadRequest());
        mvc.perform(as("ann", json(post(API + "/opportunities"), "{\"interviewDate\":\"soon\"}"))).andExpect(status().isBadRequest());
    }
}

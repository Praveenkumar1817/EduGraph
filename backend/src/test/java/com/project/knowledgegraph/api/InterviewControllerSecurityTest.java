package com.project.knowledgegraph.api;

import com.project.knowledgegraph.auth.*;
import com.project.knowledgegraph.common.ApiExceptionHandler;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.interview.controller.InterviewController;
import com.project.knowledgegraph.interview.domain.InterviewSession;
import com.project.knowledgegraph.interview.domain.RoleProfileRegistry;
import com.project.knowledgegraph.interview.dto.InterviewViews.*;
import com.project.knowledgegraph.interview.service.InterviewPrepService;
import org.junit.jupiter.api.BeforeEach;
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

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The interview endpoints with real authentication, route guards and error mapping. */
@WebMvcTest
@ContextConfiguration(classes = InterviewControllerSecurityTest.App.class)
@TestPropertySource(properties = {
        "edugraph.auth.demo-mode=false", "edugraph.auth.token-secret=unit-test-secret-that-is-32-bytes-long!"})
class InterviewControllerSecurityTest {

    private static final UUID SESSION = UUID.randomUUID();
    private static final UUID QUESTION = UUID.randomUUID();
    private static final String SESSION_URL = "/api/interview/sessions/" + SESSION;
    private static final String ANSWER_URL = SESSION_URL + "/questions/" + QUESTION + "/evaluate";

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({InterviewController.class, ApiExceptionHandler.class, AuthConfig.class, PrincipalResolver.class, TokenService.class,
            CurrentUser.class})
    static class App {}

    @Autowired MockMvc mvc;
    @Autowired TokenService tokens;
    @MockBean InterviewPrepService interviews;

    /** SESSION belongs to ann; the check is the one that the service makes. */
    @BeforeEach
    void annsSession() {
        when(interviews.getRoles()).thenReturn(new RoleProfileRegistry().all());
        when(interviews.getSession(any(), eq(SESSION))).thenAnswer(c -> {
            CurrentUser.requireOwner("ann", c.getArgument(0));
            return session();
        });
        when(interviews.generateQuestions(any(), eq(SESSION), any())).thenAnswer(c -> {
            CurrentUser.requireOwner("ann", c.getArgument(0));
            return new QuestionSet("os-7", "Deadlock", true, List.of());
        });
        when(interviews.evaluateAnswer(any(), eq(SESSION), eq(QUESTION), any())).thenAnswer(c -> {
            CurrentUser.requireOwner("ann", c.getArgument(0));
            return new AnswerResult(null, null, 50.0, 1.5, InterviewSession.Status.ACTIVE, false);
        });
        when(interviews.convertToGoal(any(), eq(SESSION), any())).thenAnswer(c -> {
            CurrentUser.requireOwner("ann", c.getArgument(0));
            return new GoalLink("g1", "p1", "w1", "t", List.of(), 3, false);
        });
    }

    private static Session session() {
        return new Session(SESSION, "backend-developer", "Backend Developer", null, null, List.of(), 5, InterviewSession.Status.ACTIVE,
                null, null, null, Instant.EPOCH, Instant.EPOCH, 0, 0, List.of());
    }

    private MockHttpServletRequestBuilder as(String user, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + tokens.issue(user, Role.STUDENT));
    }

    private static MockHttpServletRequestBuilder body(String url, String json) {
        return post(url).contentType(MediaType.APPLICATION_JSON).content(json);
    }

    @Test
    void everyEndpointNeedsAStudent() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(get("/api/interview/roles"), get("/api/interview/readiness?roleId=dsa-sde1"),
                get("/api/interview/sessions"), body("/api/interview/sessions", "{}"), get(SESSION_URL),
                body(SESSION_URL + "/generate-questions", "{}"), body(ANSWER_URL, "{\"answer\":\"a\"}"), body(SESSION_URL + "/convert-to-goal", "{}"))) {
            mvc.perform(request).andExpect(status().isUnauthorized());
            mvc.perform(request.header("Authorization", "Bearer " + tokens.issue("prof", Role.FACULTY))).andExpect(status().isForbidden());
        }
        verifyNoInteractions(interviews);
    }

    @Test
    void theSessionOfAnotherStudentIsForbiddenOnEveryEndpoint() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(get(SESSION_URL), body(SESSION_URL + "/generate-questions", "{}"),
                body(ANSWER_URL, "{\"answer\":\"a\"}"), body(SESSION_URL + "/convert-to-goal", "{}"))) {
            mvc.perform(as("bob", request)).andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("This belongs to another user"));
        }
        mvc.perform(as("ann", get(SESSION_URL))).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(SESSION.toString()));
    }

    @Test
    void theUserIsTheOneOfTheTokenWhateverTheRequestClaims() throws Exception {
        mvc.perform(as("bob", get("/api/interview/sessions?userId=ann"))).andExpect(status().isOk());
        verify(interviews).listSessions("bob");
        mvc.perform(as("bob", body("/api/interview/sessions", "{\"roleId\":\"dsa-sde1\",\"userId\":\"ann\"}"))).andExpect(status().isOk());
        verify(interviews).startSession("bob", new StartSession("dsa-sde1", null, null, null));
        mvc.perform(as("bob", get("/api/interview/sessions")).header("X-User-Id", "ann")).andExpect(status().isForbidden());
        verify(interviews, never()).listSessions("ann");
    }

    @Test
    void requestsArriveAndResultsAreReturned() throws Exception {
        mvc.perform(as("ann", get("/api/interview/roles"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5))
                .andExpect(jsonPath("$[0].domainWeights[0].priority").value("MUST_HAVE"))
                .andExpect(jsonPath("$[0].domainWeights[0].minReadinessFloor").value(0.6));
        mvc.perform(as("ann", body(ANSWER_URL, "{\"answer\":\"text\"}"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.readinessDelta").value(1.5));
        verify(interviews).evaluateAnswer("ann", SESSION, QUESTION, "text");
        mvc.perform(as("ann", post(SESSION_URL + "/generate-questions"))).andExpect(status().isOk());
        verify(interviews).generateQuestions("ann", SESSION, new GenerateQuestions(null, null, null));
        mvc.perform(as("ann", body(SESSION_URL + "/convert-to-goal", "{\"deadlineDays\":7,\"dailyMinutes\":30}"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.goalId").value("g1"));
        verify(interviews).convertToGoal("ann", SESSION, new ConvertToGoal(7, 30, null));
    }

    @Test
    void failuresKeepTheirStatusAndMessage() throws Exception {
        when(interviews.evaluateAnswer(any(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("answer is required"))
                .thenThrow(new ResourceNotFoundException("no question"))
                .thenThrow(new ConflictException("no material"))
                .thenThrow(new DependencyException(HttpStatus.GATEWAY_TIMEOUT, "too slow"));
        for (int expected : new int[]{400, 404, 409, 504}) {
            mvc.perform(as("ann", body(ANSWER_URL, "{}"))).andExpect(status().is(expected)).andExpect(jsonPath("$.error").isString());
        }
        mvc.perform(as("ann", get("/api/interview/sessions/not-a-uuid"))).andExpect(status().isBadRequest());
        mvc.perform(as("ann", get("/api/interview/readiness"))).andExpect(status().isBadRequest());
        mvc.perform(as("ann", body(SESSION_URL + "/generate-questions", "{\"difficulties\":[\"HARD\"]}"))).andExpect(status().isBadRequest());
    }
}

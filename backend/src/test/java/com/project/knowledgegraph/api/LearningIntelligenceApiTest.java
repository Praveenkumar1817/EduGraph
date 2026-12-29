package com.project.knowledgegraph.api;

import com.project.knowledgegraph.auth.*;
import com.project.knowledgegraph.common.ApiExceptionHandler;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.concept.controller.ConceptController;
import com.project.knowledgegraph.concept.domain.Concept;
import com.project.knowledgegraph.concept.service.ConceptService;
import com.project.knowledgegraph.intelligence.controller.FeynmanController;
import com.project.knowledgegraph.intelligence.dto.FeynmanResult;
import com.project.knowledgegraph.intelligence.service.FeynmanTeachBackService;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.resource.service.ResourceService;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.util.*;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** The teach-back endpoint and the learning state in the concept graph, with real authentication and error mapping. */
@WebMvcTest
@ContextConfiguration(classes = LearningIntelligenceApiTest.App.class)
@TestPropertySource(properties = {
        "edugraph.auth.demo-mode=false", "edugraph.auth.token-secret=unit-test-secret-that-is-32-bytes-long!"})
class LearningIntelligenceApiTest {

    private static final String URL = "/api/learning/sessions/s1/feynman";
    private static final List<String> QUERIES = new ArrayList<>();

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({FeynmanController.class, ConceptController.class, ApiExceptionHandler.class, AuthConfig.class,
            PrincipalResolver.class, TokenService.class, CurrentUser.class})
    static class App {
        @Bean
        CognitiveStateService cognitiveStateService() {
            return new CognitiveStateService(StubNeo4jClient.answering((cypher, params) -> {
                QUERIES.add(String.valueOf(params.get("uid")));
                if (!"ann".equals(params.get("uid"))) return List.of();
                Map<String, Object> incomplete = new HashMap<>(Map.of("conceptId", "joins", "channelSource", "QUIZ_ANSWER"));
                incomplete.put("stability", null);
                return List.of(
                        Map.of("conceptId", "sql", "pMastery", 0.8123, "stability", 3.5,
                                "lastReviewedAt", "2026-12-20T10:00:00Z", "channelSource", "FEYNMAN_TEACH_BACK"),
                        Map.of("conceptId", "model", "pMastery", 0.2, "stability", 1.0,
                                "lastReviewedAt", "2026-12-28T20:38:00Z", "channelSource", "MIGRATION"),
                        incomplete);
            }));
        }
    }

    @Autowired MockMvc mvc;
    @Autowired TokenService tokens;
    @MockBean FeynmanTeachBackService teachBack;
    @MockBean ConceptService concepts;
    @MockBean ResourceService resources;

    @BeforeEach
    void graph() {
        QUERIES.clear();
        Concept model = new Concept("model", "Model", "", "DBMS", null, null);
        Concept sql = new Concept("sql", "SQL", "A language", "DBMS", "Beginner", List.of("db"));
        sql.setPrerequisites(Set.of(new Concept("joins", "Joins", "", "DBMS", null, null)));
        when(concepts.getAllConcepts()).thenReturn(
                List.of(sql, model, new Concept("joins", "Joins", "", "DBMS", null, null), new Concept("orm", "ORM", "", "OOP", null, null)));
    }

    private MockHttpServletRequestBuilder explain(String body) {
        return post(URL).contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Authorization", "Bearer " + tokens.issue("ann", Role.STUDENT));
    }

    @Test
    void anExplanationIsSubmittedForTheAuthenticatedUser() throws Exception {
        when(teachBack.evaluate("s1", "ann", "tcp", "text")).thenReturn(new FeynmanResult("e1", "s1", "tcp", "TCP", null, null,
                new FeynmanResult.LearningEvidence(true, 0.8, "ok"), null, List.of(), List.of(), false));
        mvc.perform(explain("{\"explanation\":\"text\",\"conceptId\":\"tcp\",\"userId\":\"bob\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.evaluationId").value("e1"))
                .andExpect(jsonPath("$.learningEvidence.counted").value(true))
                .andExpect(jsonPath("$.replayed").value(false));

        mvc.perform(explain("{\"explanation\":\"text\"}").header("X-User-Id", "bob")).andExpect(status().isForbidden());
        mvc.perform(post(URL).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isUnauthorized());
        mvc.perform(explain("not json")).andExpect(status().isBadRequest());
        verify(teachBack, times(1)).evaluate(any(), any(), any(), any());
    }

    @Test
    void failuresKeepTheirStatusAndMessage() throws Exception {
        when(teachBack.evaluate(any(), any(), any(), any()))
                .thenThrow(new ConflictException("expired"))
                .thenThrow(new IllegalArgumentException("too short"))
                .thenThrow(new DependencyException(HttpStatus.GATEWAY_TIMEOUT, "too slow"));
        mvc.perform(explain("{}")).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("expired"));
        mvc.perform(explain("{}")).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("too short"));
        mvc.perform(explain("{}")).andExpect(status().isGatewayTimeout()).andExpect(jsonPath("$.error").value("too slow"));
    }

    @Test
    void conceptsCarryTheCallersStoredLearningState() throws Exception {
        mvc.perform(get("/api/concepts").header("Authorization", "Bearer " + tokens.issue("ann", Role.STUDENT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value("sql")) // the fields of a concept stay where they were
                .andExpect(jsonPath("$[0].name").value("SQL"))
                .andExpect(jsonPath("$[0].tags[0]").value("db"))
                .andExpect(jsonPath("$[0].prerequisites[0].id").value("joins"))
                .andExpect(jsonPath("$[0].pMastery").value(0.8123))
                .andExpect(jsonPath("$[0].stability").value(3.5))
                .andExpect(jsonPath("$[0].lastReviewedAt").value("2026-12-20T10:00:00Z"))
                .andExpect(jsonPath("$[0].learningState").value("REVIEWED"))
                // Stamped by a migration, which is not a review
                .andExpect(jsonPath("$[1].learningState").value("UNREVIEWED"))
                .andExpect(jsonPath("$[1].lastReviewedAt").isEmpty())
                .andExpect(jsonPath("$[1].pMastery").value(0.2))
                .andExpect(jsonPath("$[2].learningState").value("REVIEWED"))
                .andExpect(jsonPath("$[2].stability").isEmpty())
                .andExpect(jsonPath("$[3].learningState").value("UNKNOWN"))
                .andExpect(jsonPath("$[3].pMastery").isEmpty());
        org.junit.jupiter.api.Assertions.assertEquals(List.of("ann"), QUERIES, "one query for all concepts");
    }

    @Test
    void theGraphStaysPublicButShowsNobodysStateToAnUnknownCaller() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(get("/api/concepts"),
                get("/api/concepts").header("X-User-Id", "ann"), get("/api/concepts").header("Authorization", "Bearer nonsense"))) {
            mvc.perform(request).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].name").value("SQL"))
                    .andExpect(jsonPath("$[0].learningState").value("UNKNOWN"));
        }
        org.junit.jupiter.api.Assertions.assertEquals(List.of(), QUERIES);
    }
}

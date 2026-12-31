package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.*;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.dto.InterviewTask.*;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static com.project.knowledgegraph.placement.PlacementFixtures.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** What the AI service returns is checked before anything of it is used */
class PlacementAiTest {

    private final AiServiceClient client = mock(AiServiceClient.class);
    private final PlacementAi ai = new PlacementAi(client);

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void returns(Object value) {
        when(client.placement(any(), any(), any(Class.class), any())).thenReturn(value);
    }

    @Test
    void anAnalysisMayOnlyQuoteTheDescriptionAndNameKnownConcepts() {
        List<Map<String, Object>> known = List.of(Map.of("id", "c1"));
        JobAnalysis good = analysis(competency("java", Classification.EXPLICIT_MANDATORY, "c1"));
        returns(good);
        assertSame(good, ai.analyse("Backend Engineer", JD, known));
        assertThrows(DependencyException.class, () -> ai.analyse("Backend Engineer", "Something else entirely.", known), "invented requirement");
        assertThrows(DependencyException.class, () -> ai.analyse("Backend Engineer", JD, List.of()), "invented concept");
        returns(null);
        assertThrows(DependencyException.class, () -> ai.analyse("Backend Engineer", JD, known));
    }

    @Test
    void aQuestionFromMaterialNeedsARealCitation() {
        InterviewTask t = task("t", "java", Level.INTERMEDIATE, "c1");
        Map<String, Object> request = Map.of("competencyId", "java", "mode", InterviewMode.FUNDAMENTALS);
        java.util.function.Function<List<Evidence>, Offer> cited = evidence -> new Offer(new InterviewTask(t.taskKey(), t.mode(), t.kind(), t.competencyId(), t.conceptId(), t.conceptName(), t.difficulty(), t.title(), t.prompt(),
                Grounding.MATERIAL, t.criteria(), t.minutes(), null, null, null, null, evidence, null), null, false);
        Evidence quote = new Evidence("k1", null, "Notes", 1, 0, "A page is loaded");
        returns(cited.apply(List.of(quote)));
        assertNotNull(ai.nextTask(request, Map.of("k1", "A page is loaded on demand.")).task());
        assertThrows(DependencyException.class, () -> ai.nextTask(request, Map.of("k1", "Another text.")));
        returns(cited.apply(List.of()));
        assertThrows(DependencyException.class, () -> ai.nextTask(request, Map.of()));
        returns(new Offer(t, null, false));
        assertThrows(DependencyException.class, () -> ai.nextTask(Map.of("competencyId", "dbms", "mode", InterviewMode.FUNDAMENTALS), Map.of()), "asked about something else");
        returns(new Offer(null, null, false));
        assertThrows(DependencyException.class, () -> ai.nextTask(request, Map.of()), "no question and no reason");
    }

    @Test
    void anEvaluationMayOnlyQuoteTheAnswer() {
        InterviewTask t = task("t", "java", Level.INTERMEDIATE, "c1");
        AnswerEvaluation e = evaluation(Verdict.CORRECT_INCOMPLETE, Status.MET);
        returns(e);
        assertSame(e, ai.evaluate(Map.of(), t, "First. My sentence.", Map.of()));
        assertThrows(DependencyException.class, () -> ai.evaluate(Map.of(), t, "I never said that.", Map.of()));
        returns(new AnswerEvaluation(e.verdict(), false, e.criteria().subList(0, 2), List.of(), List.of(), List.of(), null, "RULES", "ok"));
        assertThrows(DependencyException.class, () -> ai.evaluate(Map.of(), t, "My sentence.", Map.of()), "a criterion is missing");
    }
}

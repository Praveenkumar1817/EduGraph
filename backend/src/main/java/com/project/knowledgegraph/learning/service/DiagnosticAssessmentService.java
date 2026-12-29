package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.learning.dto.ConceptStateDto;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Closes cold-start and passive-reading blind spots via:
 * 1. Adaptive Diagnostic Pre-Test (Binary Search on the PREREQUISITE_OF DAG)
 * 2. Explain-It-Back Free-Text Verification (DeBERTa-v3 NLI + Semantic Coverage)
 */
@Service
public class DiagnosticAssessmentService {

    private final Neo4jClient neo4jClient;
    private final AiServiceClient aiServiceClient;
    private final CognitiveStateService cognitiveStateService;
    private final AssessmentAttemptService attemptService;

    private final Map<String, DiagnosticSession> sessions = new ConcurrentHashMap<>();

    public DiagnosticAssessmentService(
            Neo4jClient neo4jClient,
            AiServiceClient aiServiceClient,
            CognitiveStateService cognitiveStateService,
            AssessmentAttemptService attemptService) {
        this.neo4jClient = neo4jClient;
        this.aiServiceClient = aiServiceClient;
        this.cognitiveStateService = cognitiveStateService;
        this.attemptService = attemptService;
    }

    public static class DiagnosticSession {
        public final String sessionId;
        public final String userId;
        public final List<Map<String, Object>> orderedConcepts;
        public int low;
        public int high;
        public int currentMid;
        public int asked = 0;
        /** The question currently shown to the student. */
        public AnswerKey.Question currentQuestion;
        public final int maxQuestions = 5;
        public final List<String> calibratedKnown = new ArrayList<>();
        public final List<String> calibratedWeak = new ArrayList<>();

        public DiagnosticSession(String sessionId, String userId, List<Map<String, Object>> orderedConcepts) {
            this.sessionId = sessionId;
            this.userId = userId;
            this.orderedConcepts = orderedConcepts;
            this.low = 0;
            this.high = orderedConcepts.size() - 1;
            this.currentMid = (this.low + this.high) / 2;
        }
    }

    public Map<String, Object> startDiagnostic(String userId, String domain) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();
        String domFilter = (domain == null || domain.isBlank() || "ALL".equalsIgnoreCase(domain.trim())) ? "" : domain.trim();

        Collection<Map<String, Object>> rows = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE $dom = '' OR coalesce(c.domain, 'General') = $dom
                OPTIONAL MATCH p = (pre:Concept)-[:PREREQUISITE_OF*1..6]->(c)
                WITH c, max(coalesce(length(p), 0)) AS topoDepth
                RETURN c.id AS id,
                       c.name AS name,
                       coalesce(c.domain, 'General') AS domain,
                       coalesce(c.description, '') AS description,
                       topoDepth
                ORDER BY topoDepth ASC, coalesce(c.downstreamUnlockCount, 0) DESC, c.name ASC
                LIMIT 31
                """)
                .bind(domFilter).to("dom")
                .fetch()
                .all();

        List<Map<String, Object>> ordered = new ArrayList<>(rows);
        if (ordered.isEmpty()) {
            return Map.of("done", true, "message", "No concepts available for diagnostic calibration.");
        }

        String sid = UUID.randomUUID().toString();
        DiagnosticSession session = new DiagnosticSession(sid, uid, ordered);
        sessions.put(sid, session);
        return buildNextStepResponse(session);
    }

    /** Grades the chosen option against the question the session is waiting for. */
    public Map<String, Object> submitDiagnosticAnswer(String sessionId, String userId, int stepNumber, int selectedIndex) {
        return answerStep(sessionId, userId, stepNumber, session -> {
            AnswerKey.Question question = session.currentQuestion;
            if (question == null) throw new IllegalArgumentException("This question cannot be answered by option index");
            AssessmentSubmission.requireOption(selectedIndex, question.optionCount());
            return selectedIndex == question.correctIndex();
        });
    }

    public Map<String, Object> submitDiagnosticAnswer(String sessionId, String userId, int stepNumber, boolean isCorrect) {
        return answerStep(sessionId, userId, stepNumber, session -> isCorrect);
    }

    private Map<String, Object> answerStep(
            String sessionId, String userId, int stepNumber, Predicate<DiagnosticSession> grader) {
        DiagnosticSession session = sessions.get(sessionId);
        if (session == null) {
            return Map.of("done", true, "error", "Diagnostic session expired or not found.");
        }
        CurrentUser.requireOwner(session.userId, userId);
        synchronized (session) { // a parallel duplicate waits here and then finds its step already answered
            if (stepNumber != session.asked + 1) {
                throw new ConflictException("Step " + stepNumber + " is not the open question; it may have been answered already");
            }
            return advance(session, grader.test(session));
        }
    }

    private Map<String, Object> advance(DiagnosticSession session, boolean isCorrect) {
        Map<String, Object> cur = session.orderedConcepts.get(session.currentMid);
        String cid = String.valueOf(cur.get("id"));
        String cname = String.valueOf(cur.get("name"));

        if (isCorrect) {
            // Calibrate this concept and its prerequisites up to currentMid as known
            cognitiveStateService.updateFromObservation(session.userId, cid, "MARK_MASTERED", 1.0);
            neo4jClient.query("""
                    MATCH (pre:Concept)-[:PREREQUISITE_OF*1..4]->(c:Concept {id: $cid})
                    WITH DISTINCT pre
                    OPTIONAL MATCH (:User {id: $uid})-[:HAS_STATE]->(s:ConceptState)-[:FOR_CONCEPT]->(pre)
                    WHERE s IS NULL OR s.pMastery < 0.80
                    RETURN pre.id AS preId
                    """)
                    .bind(cid).to("cid")
                    .bind(session.userId).to("uid")
                    .fetch()
                    .all()
                    .forEach(r -> cognitiveStateService.updateFromObservation(
                            session.userId, String.valueOf(r.get("preId")), "MARK_MASTERED", 1.0
                    ));
            session.calibratedKnown.add(cname);
            session.low = session.currentMid + 1;
        } else {
            cognitiveStateService.updateFromObservation(session.userId, cid, "MARK_NEEDS_REVIEW", 0.0);
            session.calibratedWeak.add(cname);
            session.high = session.currentMid - 1;
        }
        session.asked++; // only now, so that a step whose mastery update failed can be repeated

        if (session.low > session.high || session.asked >= session.maxQuestions) {
            sessions.remove(session.sessionId);
            String frontierName = session.low < session.orderedConcepts.size()
                    ? String.valueOf(session.orderedConcepts.get(session.low).get("name"))
                    : "Advanced Mastery";

            Map<String, Object> done = new LinkedHashMap<>();
            done.put("done", true);
            done.put("questionsAsked", session.asked);
            done.put("calibratedKnown", session.calibratedKnown);
            done.put("calibratedWeak", session.calibratedWeak);
            done.put("frontierConcept", frontierName);
            done.put("summary", "Calibrated your DAG frontier at \"" + frontierName + "\" in " + session.asked + " adaptive questions.");
            return done;
        }

        session.currentMid = (session.low + session.high) / 2;
        return buildNextStepResponse(session);
    }

    private Map<String, Object> buildNextStepResponse(DiagnosticSession session) {
        Map<String, Object> concept = session.orderedConcepts.get(session.currentMid);
        String cid = String.valueOf(concept.get("id"));
        String cname = String.valueOf(concept.get("name"));
        String domain = String.valueOf(concept.get("domain"));
        String desc = String.valueOf(concept.get("description"));

        Map<String, Object> questionObj = generateSingleProbeQuestion(cid, cname, domain, desc, session.orderedConcepts);

        List<AnswerKey.Question> key = AnswerKey.ofQuiz(Map.of("questions", List.of(questionObj))).questions();
        session.currentQuestion = key.isEmpty() ? null : key.get(0);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("done", false);
        out.put("sessionId", session.sessionId);
        out.put("stepNumber", session.asked + 1);
        out.put("maxSteps", Math.min(session.maxQuestions, session.orderedConcepts.size()));
        out.put("totalConceptsInDag", session.orderedConcepts.size());
        out.put("dagIndex", session.currentMid + 1);
        out.put("conceptId", cid);
        out.put("conceptName", cname);
        out.put("domain", domain);
        out.put("question", questionObj);
        return out;
    }

    private Map<String, Object> generateSingleProbeQuestion(
            String cid,
            String cname,
            String domain,
            String desc,
            List<Map<String, Object>> pool) {
        // Prefer chunk-grounded question via AI service if linked chunks exist
        Collection<Map<String, Object>> chunkRows = neo4jClient.query("""
                MATCH (ch:Chunk)-[:MENTIONS]->(c:Concept {id: $cid})
                OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                RETURN ch.id AS chunkId,
                       r.id AS resourceId,
                       coalesce(r.title, 'Uploaded Notes') AS resourceTitle,
                       coalesce(ch.pageNumber, 1) AS pageNumber,
                       ch.content AS content
                LIMIT 3
                """).bind(cid).to("cid").fetch().all();

        if (!chunkRows.isEmpty()) {
            Map<String, Object> quiz = aiServiceClient.generateMicroQuiz(cid, cname, domain, new ArrayList<>(chunkRows));
            if (quiz != null && quiz.get("questions") instanceof List<?> qs && !qs.isEmpty()) {
                @SuppressWarnings("unchecked")
                Map<String, Object> firstQ = (Map<String, Object>) qs.get(0);
                return firstQ;
            }
        }

        // Fallback: definition-based probe using concept description & same-pool distractors
        List<String> distractors = new ArrayList<>();
        for (Map<String, Object> p : pool) {
            String pn = String.valueOf(p.get("name"));
            if (!pn.equals(cname)) distractors.add(pn);
            if (distractors.size() >= 3) break;
        }
        while (distractors.size() < 3) {
            distractors.add("Unrelated Concept " + (distractors.size() + 1));
        }

        int correctIdx = Math.abs(cname.hashCode()) % 4;
        List<String> options = new ArrayList<>(distractors);
        options.add(correctIdx, cname);

        String promptText = !desc.isBlank()
                ? "Which " + domain + " concept is described as: \"" + desc.replaceAll("(?i)\\b" + java.util.regex.Pattern.quote(cname) + "\\b", "_____") + "\"?"
                : "Which concept belongs to " + domain + " and serves as a building block in this topic?";

        Map<String, Object> q = new LinkedHashMap<>();
        q.put("question", promptText);
        q.put("options", options);
        q.put("correctIndex", correctIdx);
        q.put("explanation", cname + (!desc.isBlank() ? ": " + desc : " (" + domain + ")"));
        return q;
    }

    public Map<String, Object> verifyStudentExplanation(String conceptId, String userId, String explanation) {
        String uid = (userId == null || userId.isBlank()) ? GraphMetricsService.DEFAULT_USER_ID : userId.trim();

        Optional<Map<String, Object>> rowOpt = neo4jClient.query("""
                MATCH (c:Concept {id: $cid})
                OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                RETURN c.name AS name,
                       coalesce(c.description, '') AS description,
                       collect(DISTINCT CASE WHEN ch IS NOT NULL THEN {
                           chunkId: ch.id,
                           resourceId: r.id,
                           resourceTitle: coalesce(r.title, 'Uploaded Notes'),
                           pageNumber: coalesce(ch.pageNumber, 1),
                           content: ch.content
                       } END)[0..5] AS chunks
                """)
                .bind(conceptId).to("cid")
                .fetch()
                .one();

        if (rowOpt.isEmpty()) {
            return Map.of("error", "Concept not found");
        }
        Map<String, Object> row = rowOpt.get();
        String cname = String.valueOf(row.getOrDefault("name", "Concept"));
        String desc = String.valueOf(row.getOrDefault("description", ""));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> chunks = ((List<Map<String, Object>>) row.getOrDefault("chunks", List.of()))
                .stream().filter(Objects::nonNull).toList();

        if (chunks.isEmpty() && !desc.isBlank()) {
            chunks = List.of(Map.of(
                    "chunkId", conceptId,
                    "resourceId", "",
                    "resourceTitle", "Syllabus Definition",
                    "pageNumber", 1,
                    "content", desc
            ));
        }

        Map<String, Object> verification = aiServiceClient.verifyExplanation(conceptId, cname, explanation, chunks);
        // Without a verdict there is no evidence: leave mastery alone and let the student submit the same text again.
        Double verified = verification != null && verification.get("comprehensionScore") instanceof Number n
                ? Double.valueOf(n.doubleValue())
                : null;
        double score = verified != null ? verified : 0.5;
        ConceptStateDto updatedState = verified != null
                ? attemptService.recordExplanation(conceptId, uid, explanation, verified)
                : null;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("verification", verification != null ? verification : Map.of(
                "conceptId", conceptId,
                "conceptName", cname,
                "comprehensionScore", score,
                "verdict", "UNAVAILABLE",
                "coveredPoints", List.of(),
                "missingPoints", List.of(),
                "misconceptions", List.of()
        ));
        out.put("updatedState", updatedState);
        return out;
    }
}

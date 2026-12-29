package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Classification;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Sentence;
import com.project.knowledgegraph.intelligence.dto.FeynmanResult;
import com.project.knowledgegraph.intelligence.repository.LearningInterventionRepository;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Feynman teach-back: the student explains a session's concept, and every sentence is checked against the uploaded
 * material linked to that concept. The passages always come from the graph, never from the client.
 *
 * <p>Explanations are personal. They are stored, but must not appear in logs or error messages.
 */
@Service
public class FeynmanTeachBackService {

    static final int MAX_CHARS = 2000;
    private static final int MAX_CHUNKS = 8;
    /** Shorter matches with the material can be coincidence: "SQL is a declarative language." */
    private static final int MIN_COPIED_WORDS = 7;

    private static final Logger log = LoggerFactory.getLogger(FeynmanTeachBackService.class);

    private final LearningInterventionRepository interventionRepo;
    private final LearningWorkflowEngine workflowEngine;
    private final LearningMemoryService memoryService;
    private final FeynmanRecorder recorder;
    private final AiServiceClient aiServiceClient;
    private final Neo4jClient neo4jClient;
    private final Duration sessionTtl;

    public FeynmanTeachBackService(
            LearningInterventionRepository interventionRepo,
            LearningWorkflowEngine workflowEngine,
            LearningMemoryService memoryService,
            FeynmanRecorder recorder,
            AiServiceClient aiServiceClient,
            Neo4jClient neo4jClient,
            @Value("${edugraph.feynman.session-ttl:24h}") Duration sessionTtl) {
        this.interventionRepo = interventionRepo;
        this.workflowEngine = workflowEngine;
        this.memoryService = memoryService;
        this.recorder = recorder;
        this.aiServiceClient = aiServiceClient;
        this.neo4jClient = neo4jClient;
        this.sessionTtl = sessionTtl;
    }

    /** @param conceptId the concept the student believes to be explaining; optional */
    public FeynmanResult evaluate(String sessionId, String userId, String conceptId, String explanation) {
        if (explanation == null || explanation.isBlank()) throw new IllegalArgumentException("explanation is required");
        if (explanation.length() > MAX_CHARS) {
            throw new IllegalArgumentException("The explanation is longer than " + MAX_CHARS + " characters");
        }
        if (explanation.indexOf('\0') >= 0) throw new IllegalArgumentException("The explanation contains invalid characters");

        LearningIntervention session = interventionRepo.findByIdAndUserId(sessionId, userId)
                .orElseThrow(() -> new ResourceNotFoundException("Session not found"));
        if (conceptId != null && !conceptId.equals(session.getConceptId())) {
            throw new IllegalArgumentException("The session is about another concept");
        }
        // Repeating a request is always safe, also when the session is over by now.
        Optional<FeynmanResult> existing = recorder.findResult(sessionId, explanation);
        if (existing.isPresent()) return existing.get();
        requireActive(session);

        List<Map<String, Object>> chunks = findChunks(session.getConceptId());
        if (chunks.isEmpty()) {
            throw new ConflictException("No uploaded material covers " + session.getConceptName()
                    + " yet, so an explanation cannot be checked");
        }
        List<StudentLearningMemory> open = memoryService.getOpenMisconceptions(userId, session.getConceptId());
        FeynmanEvaluation evaluation = aiServiceClient.evaluateFeynman(session.getConceptName(), explanation, chunks,
                open.stream().map(m -> Map.<String, Object>of(
                        "id", m.getId(), "claim", m.getClaim(), "source_quote", m.getEvidenceQuote())).toList());

        Map<String, String> contents = chunks.stream()
                .collect(Collectors.toMap(c -> (String) c.get("chunk_id"), c -> (String) c.get("content")));
        if (!isSound(evaluation, contents, open.stream().map(StudentLearningMemory::getId).collect(Collectors.toSet()))) {
            log.error("The AI service returned an inconsistent evaluation for session {}", sessionId);
            throw new DependencyException(HttpStatus.BAD_GATEWAY,
                    "The explanation checker gave an unusable answer. Nothing was recorded; please try again.");
        }
        List<String> shown = Stream.concat(contents.values().stream(), Stream.ofNullable(session.getContentSummary())).toList();
        FeynmanResult result = store(session, explanation, evaluation, copiedSentences(evaluation, shown));
        log.info("Feynman evaluation {} of session {}: coverage {}, counted {}, {} misconception(s)", result.evaluationId(),
                sessionId, evaluation.coverageScore(), result.learningEvidence().counted(), result.recordedMisconceptions().size());
        return result;
    }

    private void requireActive(LearningIntervention session) {
        if (!"EXECUTED".equals(session.getStatus())) {
            throw new ConflictException("This session was already completed");
        }
        Instant started = session.getExecutedAt() == null ? session.getCreatedAt() : session.getExecutedAt();
        if (started.plus(sessionTtl).isBefore(Instant.now())) {
            throw new ConflictException("This session has expired; start a new one");
        }
        if (session.getWorkflowId() != null) {
            workflowEngine.requireExecutableWorkflow(session.getWorkflowId(), session.getUserId());
        }
    }

    /** The passages that match the concept best, in the format of the AI service. */
    private List<Map<String, Object>> findChunks(String conceptId) {
        return neo4jClient.query("""
                MATCH (ch:Chunk)-[m:MENTIONS]->(:Concept {id: $cid})
                WHERE trim(coalesce(ch.content, '')) <> ''
                WITH ch, max(coalesce(m.similarity, 0.0)) AS similarity
                ORDER BY similarity DESC, ch.id
                LIMIT $limit
                OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                WITH ch, similarity, head(collect(r)) AS r
                RETURN ch.id AS chunk_id,
                       left(ch.content, 20000) AS content,
                       r.id AS resource_id,
                       r.title AS resource_title,
                       ch.pageNumber AS page_number
                ORDER BY similarity DESC, chunk_id
                """)
                .bind(conceptId).to("cid")
                .bind(MAX_CHUNKS).to("limit")
                .fetch().all()
                .stream().toList();
    }

    /** Whether the verdicts are complete and every quote really is in the passage it refers to. */
    static boolean isSound(FeynmanEvaluation e, Map<String, String> contents, Set<String> openMisconceptions) {
        if (e == null || e.coverageScore() == null || e.coverageScore() < 0 || e.coverageScore() > 100
                || e.sentenceEvaluations() == null || e.sentenceEvaluations().isEmpty()
                || e.coveredKeyPoints() == null || e.missingKeyPoints() == null
                || e.correctedMisconceptionIds() == null
                || !openMisconceptions.containsAll(e.correctedMisconceptionIds())) {
            return false;
        }
        for (Sentence s : e.sentenceEvaluations()) {
            if (s.originalSentence() == null || s.originalSentence().isBlank() || s.classification() == null
                    || (s.confidence() != null && !(s.confidence() >= 0 && s.confidence() <= 1))
                    || (s.repeatsMisconceptionId() != null && !openMisconceptions.contains(s.repeatsMisconceptionId()))
                    || (s.classification() == Classification.ENTAILED && isEmpty(s.supportingEvidence()))
                    || (s.classification() == Classification.CONTRADICTED
                        && (isEmpty(s.counterEvidence()) || s.misconception() == null || s.misconception().isBlank()))) {
                return false;
            }
        }
        return Stream.concat(
                        Stream.of(e.coveredKeyPoints(), e.missingKeyPoints()),
                        e.sentenceEvaluations().stream().flatMap(s -> Stream.of(s.supportingEvidence(), s.counterEvidence())))
                .filter(Objects::nonNull)
                .flatMap(List::stream)
                .allMatch(q -> q.quote() != null && !q.quote().isBlank() && q.chunkId() != null
                        && contents.getOrDefault(q.chunkId(), "").contains(q.quote()));
    }

    private static boolean isEmpty(List<Evidence> evidence) {
        return evidence == null || evidence.isEmpty();
    }

    /** Sentences that appear word for word in what the student could read. */
    static Set<String> copiedSentences(FeynmanEvaluation evaluation, Collection<String> shown) {
        List<String> sources = shown.stream().map(FeynmanTeachBackService::words).toList();
        return evaluation.sentenceEvaluations().stream().map(Sentence::originalSentence)
                .filter(s -> words(s).trim().split(" ").length >= MIN_COPIED_WORDS && sources.stream().anyMatch(t -> t.contains(words(s))))
                .collect(Collectors.toSet());
    }

    /** The words with a space around each, without citation markers and punctuation. */
    private static String words(String text) {
        return " " + text.toLowerCase(Locale.ROOT).replaceAll("\\[\\d+]", " ").replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }

    private FeynmanResult store(LearningIntervention session, String explanation, FeynmanEvaluation evaluation, Set<String> copied) {
        try {
            return recorder.record(session, explanation, evaluation, copied);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("This explanation is being submitted twice at the same time; please try again");
        } catch (DataAccessException | TransactionException e) {
            log.error("Could not store the Feynman evaluation of session {}: {}", session.getId(), e.getClass().getSimpleName());
            throw new DependencyException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The result could not be saved. Please try again; an explanation never counts twice.");
        }
    }
}

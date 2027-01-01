package com.project.knowledgegraph.interview.service;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.LearningWorkflow;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.intelligence.service.LearningWorkflowEngine;
import com.project.knowledgegraph.intelligence.service.SourcePassages;
import com.project.knowledgegraph.interview.domain.InterviewAttempt;
import com.project.knowledgegraph.interview.domain.InterviewQuestion;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.Difficulty;
import com.project.knowledgegraph.interview.domain.InterviewSession;
import com.project.knowledgegraph.interview.domain.RoleProfile;
import com.project.knowledgegraph.interview.domain.RoleProfileRegistry;
import com.project.knowledgegraph.interview.dto.GeneratedQuestions;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation.Classification;
import com.project.knowledgegraph.interview.dto.InterviewEvaluation.RubricBand;
import com.project.knowledgegraph.interview.dto.InterviewViews.*;
import com.project.knowledgegraph.interview.dto.RoleReadiness;
import com.project.knowledgegraph.interview.repository.InterviewAttemptRepository;
import com.project.knowledgegraph.interview.repository.InterviewQuestionRepository;
import com.project.knowledgegraph.interview.repository.InterviewSessionRepository;
import com.project.knowledgegraph.learning.dto.ConceptLearningState;
import com.project.knowledgegraph.learning.service.CognitiveStateService;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Mock interviews: questions about the concepts a student has to work on, graded against the student's own material.
 * An answer changes mastery, review schedule and misconceptions through the same services as every other exercise.
 *
 * <p>No transaction is open while the AI service works. Answers are personal: they are stored, but must not appear in
 * logs or error messages.
 */
@Service
public class InterviewPrepService {

    static final int MAX_ANSWER_CHARS = 4000;
    private static final int MAX_CHUNKS = 8;
    private static final int DEFAULT_QUESTIONS = 5;
    private static final int MAX_QUESTIONS = 9;
    private static final int MAX_FOCUS_CONCEPTS = 5;
    private static final int GOAL_CONCEPTS = 5;
    private static final int MAX_COMPANY_CHARS = 120;

    private static final Logger log = LoggerFactory.getLogger(InterviewPrepService.class);

    private final RoleProfileRegistry roles;
    private final InterviewReadinessService readinessService;
    private final InterviewRecorder recorder;
    private final InterviewSessionRepository sessions;
    private final InterviewQuestionRepository questions;
    private final InterviewAttemptRepository attempts;
    private final LearningMemoryService memoryService;
    private final CognitiveStateService cognitiveStateService;
    private final LearningWorkflowEngine workflowEngine;
    private final AiServiceClient aiServiceClient;
    private final Neo4jClient neo4jClient;

    public InterviewPrepService(
            RoleProfileRegistry roles, InterviewReadinessService readinessService, InterviewRecorder recorder,
            InterviewSessionRepository sessions, InterviewQuestionRepository questions, InterviewAttemptRepository attempts,
            LearningMemoryService memoryService, CognitiveStateService cognitiveStateService,
            LearningWorkflowEngine workflowEngine, AiServiceClient aiServiceClient, Neo4jClient neo4jClient) {
        this.roles = roles;
        this.readinessService = readinessService;
        this.recorder = recorder;
        this.sessions = sessions;
        this.questions = questions;
        this.attempts = attempts;
        this.memoryService = memoryService;
        this.cognitiveStateService = cognitiveStateService;
        this.workflowEngine = workflowEngine;
        this.aiServiceClient = aiServiceClient;
        this.neo4jClient = neo4jClient;
    }

    public List<RoleProfile> getRoles() {
        return roles.all();
    }

    public RoleReadiness getReadiness(String userId, String roleId, String targetCompany) {
        return readinessService.assess(userId, roleId, company(targetCompany));
    }

    // --- sessions ---------------------------------------------------------------------------------

    public Session startSession(String userId, StartSession request) {
        RoleProfile role = roles.get(request.roleId());
        List<String> focus = conceptIds(request.focusConceptIds(), MAX_FOCUS_CONCEPTS);
        Map<String, String> names = focus.isEmpty() ? Map.of() : findConcepts(focus).stream()
                .collect(Collectors.toMap(Concept::id, Concept::name));
        int count = between(request.questionCount(), DEFAULT_QUESTIONS, 1, MAX_QUESTIONS, "questionCount");
        String company = company(request.targetCompany());
        InterviewSession session = recorder.start(new InterviewSession(userId, role.roleId(), company,
                focus.isEmpty() ? null : focus.stream().map(names::get).collect(Collectors.joining(", ")), focus, count,
                readinessService.assess(userId, role.roleId(), company).overallReadinessPct()));
        return view(session, List.of(), Set.of(), null);
    }

    public List<Session> listSessions(String userId) {
        List<InterviewSession> own = sessions.findTop50ByUserIdOrderByCreatedAtDesc(userId);
        if (own.isEmpty()) return List.of();
        List<UUID> ids = own.stream().map(InterviewSession::getId).toList();
        Map<UUID, List<InterviewQuestion>> asked = questions.findBySessionIdIn(ids).stream()
                .collect(Collectors.groupingBy(InterviewQuestion::getSessionId));
        Map<UUID, Set<UUID>> answered = attempts.findAnswered(ids).stream()
                .collect(Collectors.groupingBy(r -> (UUID) r[0], Collectors.mapping(r -> (UUID) r[1], Collectors.toSet())));
        return own.stream().map(s -> view(s, asked.getOrDefault(s.getId(), List.of()),
                answered.getOrDefault(s.getId(), Set.of()), null)).toList();
    }

    public Session getSession(String userId, UUID sessionId) {
        InterviewSession session = requireSession(userId, sessionId);
        List<InterviewQuestion> asked = questions.findBySessionIdOrderBySequenceOrderAsc(sessionId);
        List<InterviewAttempt> given = attempts.findBySessionIdOrderBySubmittedAtAsc(sessionId);
        return view(session, asked, given.stream().map(InterviewAttempt::getQuestionId).collect(Collectors.toSet()),
                view(asked, given, userId));
    }

    private InterviewSession requireSession(String userId, UUID sessionId) {
        InterviewSession session = sessions.findById(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Interview session not found"));
        CurrentUser.requireOwner(session.getUserId(), userId);
        return session;
    }

    // --- questions --------------------------------------------------------------------------------

    /**
     * Questions about one concept. If some of the wanted kind still wait for an answer they are returned, so that
     * sending the request twice does not ask twice.
     */
    public QuestionSet generateQuestions(String userId, UUID sessionId, GenerateQuestions request) {
        InterviewSession session = requireSession(userId, sessionId);
        int count = between(request.count(), session.getQuestionCount(), 1, MAX_QUESTIONS, "count");
        Set<Difficulty> difficulties = request.difficulties() == null || request.difficulties().isEmpty()
                ? EnumSet.allOf(Difficulty.class) : EnumSet.copyOf(request.difficulties());
        List<InterviewQuestion> asked = questions.findBySessionIdOrderBySequenceOrderAsc(sessionId);
        if (Boolean.TRUE.equals(request.spreadConcepts())
                && (request.conceptId() == null || request.conceptId().isBlank())
                && session.getFocusConceptIds().isEmpty()) {
            return generateSpreadQuestions(userId, session, asked, difficulties, count);
        }
        String conceptId = request.conceptId() != null && !request.conceptId().isBlank()
                ? request.conceptId().trim() : nextConcept(session, asked);
        Concept concept = findConcepts(List.of(conceptId)).get(0);

        List<InterviewQuestion> waiting = unanswered(asked, sessionId, conceptId, difficulties);
        if (!waiting.isEmpty()) return new QuestionSet(conceptId, concept.name(), false, view(waiting, List.of(), userId));

        List<Map<String, Object>> chunks = requireMaterial(conceptId, concept.name());
        RoleProfile role = roles.get(session.getRoleId());
        Map<String, Object> body = new HashMap<>(Map.of(
                "conceptName", concept.name(),
                "domain", concept.domain(),
                "roleTitle", role.title(),
                "chunks", forAi(chunks),
                "difficulties", difficulties.stream().map(Enum::name).toList(),
                "count", count,
                "excludePrompts", asked.stream().filter(q -> q.getConceptId().equals(conceptId))
                        .map(InterviewQuestion::getPromptText).limit(100).toList()));
        if (session.getTargetCompany() != null) body.put("targetCompany", session.getTargetCompany());
        GeneratedQuestions generated = aiServiceClient.generateInterviewQuestions(body);
        if (!isSound(generated, contents(chunks))) {
            log.error("The AI service returned unusable questions for session {}", sessionId);
            throw new DependencyException(HttpStatus.BAD_GATEWAY, "The question generator gave an unusable answer. Please try again.");
        }
        if (generated.questions().isEmpty()) {
            throw new ConflictException("There are no further questions about " + concept.name() + " in this session. Choose another concept");
        }

        Set<UUID> added = new HashSet<>();
        List<InterviewQuestion> stored = recorder.addQuestions(session,
                existing -> unanswered(existing, sessionId, conceptId, difficulties),
                next -> {
                    List<InterviewQuestion> fresh = new ArrayList<>();
                    for (GeneratedQuestions.Question q : generated.questions()) {
                        fresh.add(new InterviewQuestion(sessionId, conceptId, concept.name(), concept.domain(), q.difficulty(),
                                q.questionType(), q.prompt(), q.expectedKeyPoints(), q.citations(), q.generationMode(),
                                next + fresh.size()));
                    }
                    fresh.forEach(q -> added.add(q.getId()));
                    return fresh;
                });
        return new QuestionSet(conceptId, concept.name(), !added.isEmpty(), view(stored, List.of(), userId));
    }

    /** Generates up to `count` questions spread evenly across covered role concepts so a drill tests breadth. */
    private QuestionSet generateSpreadQuestions(
            String userId, InterviewSession session, List<InterviewQuestion> asked,
            Set<Difficulty> difficulties, int count) {
        Set<UUID> answeredIds = attempts.findBySessionIdOrderBySubmittedAtAsc(session.getId()).stream()
                .map(InterviewAttempt::getQuestionId).collect(Collectors.toSet());
        List<InterviewQuestion> existingOpen = asked.stream()
                .filter(q -> difficulties.contains(q.getDifficulty()) && !answeredIds.contains(q.getId()))
                .toList();
        if (!existingOpen.isEmpty()) {
            InterviewQuestion first = existingOpen.get(0);
            return new QuestionSet(first.getConceptId(), first.getConceptName(), false, view(existingOpen, List.of(), userId));
        }

        RoleReadiness readiness = readinessService.assess(session.getUserId(), session.getRoleId(), null);
        List<String> candidateIds = Stream.concat(
                readiness.gaps().stream().filter(RoleReadiness.Gap::hasMaterial).map(RoleReadiness.Gap::conceptId),
                readiness.concepts().stream().filter(RoleReadiness.ConceptOption::hasMaterial)
                        .sorted(Comparator.comparing(c -> c.masteryPct() == null ? 0 : c.masteryPct()))
                        .map(RoleReadiness.ConceptOption::conceptId)).distinct().toList();
        if (candidateIds.isEmpty()) {
            throw new ConflictException("None of your uploaded material covers this role yet. "
                    + "Upload notes about one of its subjects first");
        }

        Map<String, Long> times = asked.stream().collect(Collectors.groupingBy(InterviewQuestion::getConceptId, Collectors.counting()));
        List<String> sortedIds = candidateIds.stream()
                .sorted(Comparator.comparing(id -> times.getOrDefault(id, 0L)))
                .toList();

        Map<String, Concept> conceptMap = findConcepts(sortedIds).stream()
                .collect(Collectors.toMap(Concept::id, c -> c));
        RoleProfile role = roles.get(session.getRoleId());
        List<Difficulty> diffCycle = List.of(Difficulty.BASIC, Difficulty.INTERMEDIATE, Difficulty.PRACTICAL);

        List<InterviewQuestion> built = new ArrayList<>();
        int diffIdx = 0;
        // Walk candidate concepts in round-robin passes so one un-extractable concept skips cleanly to reach `count`
        Set<String> unusable = new HashSet<>();
        int maxPasses = Math.max(1, count);
        for (int pass = 0; pass < maxPasses && built.size() < count; pass++) {
            boolean madeProgress = false;
            for (String cid : sortedIds) {
                if (built.size() >= count) break;
                if (unusable.contains(cid)) continue;
                Concept c = conceptMap.get(cid);
                if (c == null) { unusable.add(cid); continue; }
                List<Map<String, Object>> chunks = SourcePassages.find(neo4jClient, cid, MAX_CHUNKS);
                if (chunks.isEmpty()) { unusable.add(cid); continue; }

                Difficulty chosen = diffCycle.get((diffIdx++) % diffCycle.size());
                List<String> chosenDiffs = difficulties.contains(chosen)
                        ? List.of(chosen.name())
                        : difficulties.stream().map(Enum::name).toList();

                Map<String, Object> body = new HashMap<>(Map.of(
                        "conceptName", c.name(),
                        "domain", c.domain(),
                        "roleTitle", role.title(),
                        "chunks", forAi(chunks),
                        "difficulties", chosenDiffs,
                        "count", 1,
                        "excludePrompts", Stream.concat(
                                asked.stream().filter(q -> q.getConceptId().equals(cid)).map(InterviewQuestion::getPromptText),
                                built.stream().filter(q -> q.getConceptId().equals(cid)).map(InterviewQuestion::getPromptText))
                                .limit(100).toList()));
                if (session.getTargetCompany() != null) body.put("targetCompany", session.getTargetCompany());

                try {
                    GeneratedQuestions generated = aiServiceClient.generateInterviewQuestions(body);
                    if (!isSound(generated, contents(chunks)) || generated.questions().isEmpty()) {
                        unusable.add(cid);
                        continue;
                    }
                    GeneratedQuestions.Question q = generated.questions().get(0);
                    built.add(new InterviewQuestion(session.getId(), cid, c.name(), c.domain(), q.difficulty(),
                            q.questionType(), q.prompt(), q.expectedKeyPoints(), q.citations(), q.generationMode(), 0));
                    madeProgress = true;
                } catch (DependencyException | ConflictException ex) {
                    log.debug("Skipping spread concept {} for session {}: {}", cid, session.getId(), ex.getMessage());
                    unusable.add(cid);
                }
            }
            if (!madeProgress) break;
        }
        if (built.isEmpty()) {
            throw new ConflictException("There are no further questions available for this role. Choose another role or add notes.");
        }

        List<InterviewQuestion> stored = recorder.addQuestions(session,
                existing -> {
                    Set<UUID> done = attempts.findBySessionIdOrderBySubmittedAtAsc(session.getId()).stream()
                            .map(InterviewAttempt::getQuestionId).collect(Collectors.toSet());
                    return existing.stream().filter(q -> difficulties.contains(q.getDifficulty()) && !done.contains(q.getId())).toList();
                },
                next -> {
                    List<InterviewQuestion> ordered = new ArrayList<>(built.size());
                    for (int i = 0; i < built.size(); i++) {
                        InterviewQuestion q = built.get(i);
                        ordered.add(new InterviewQuestion(session.getId(), q.getConceptId(), q.getConceptName(), q.getDomain(),
                                q.getDifficulty(), q.getQuestionType(), q.getPromptText(), q.getExpectedKeyPoints(),
                                q.getSourceCitations(), q.getGenerationMode(), next + i));
                    }
                    return ordered;
                });
        InterviewQuestion lead = stored.get(0);
        return new QuestionSet(lead.getConceptId(), lead.getConceptName(), true, view(stored, List.of(), userId));
    }

    private List<InterviewQuestion> unanswered(
            List<InterviewQuestion> asked, UUID sessionId, String conceptId, Set<Difficulty> difficulties) {
        Set<UUID> answered = attempts.findBySessionIdOrderBySubmittedAtAsc(sessionId).stream()
                .map(InterviewAttempt::getQuestionId).collect(Collectors.toSet());
        return asked.stream().filter(q -> q.getConceptId().equals(conceptId) && difficulties.contains(q.getDifficulty())
                && !answered.contains(q.getId())).toList();
    }

    /** The first concept to work on that this session has not asked about, or has asked about least. */
    private String nextConcept(InterviewSession session, List<InterviewQuestion> asked) {
        List<String> candidates = session.getFocusConceptIds();
        if (candidates.isEmpty()) {
            RoleReadiness readiness = readinessService.assess(session.getUserId(), session.getRoleId(), null);
            candidates = Stream.concat(
                    readiness.gaps().stream().filter(RoleReadiness.Gap::hasMaterial).map(RoleReadiness.Gap::conceptId),
                    readiness.concepts().stream().filter(RoleReadiness.ConceptOption::hasMaterial)
                            .sorted(Comparator.comparing(c -> c.masteryPct() == null ? 0 : c.masteryPct()))
                            .map(RoleReadiness.ConceptOption::conceptId)).distinct().toList();
        }
        Map<String, Long> times = asked.stream().collect(Collectors.groupingBy(InterviewQuestion::getConceptId, Collectors.counting()));
        return candidates.stream().min(Comparator.comparing(id -> times.getOrDefault(id, 0L))) // the first of the smallest
                .orElseThrow(() -> new ConflictException("None of your uploaded material covers this role yet. "
                        + "Upload notes about one of its subjects first"));
    }

    // --- answers ----------------------------------------------------------------------------------

    public AnswerResult evaluateAnswer(String userId, UUID sessionId, UUID questionId, String answer) {
        if (answer == null || answer.isBlank()) throw new IllegalArgumentException("answer is required");
        if (answer.length() > MAX_ANSWER_CHARS) {
            throw new IllegalArgumentException("The answer is longer than " + MAX_ANSWER_CHARS + " characters");
        }
        if (answer.indexOf('\0') >= 0) throw new IllegalArgumentException("The answer contains invalid characters");

        InterviewSession session = requireSession(userId, sessionId);
        InterviewQuestion question = questions.findById(questionId).filter(q -> q.getSessionId().equals(sessionId))
                .orElseThrow(() -> new ResourceNotFoundException("Question not found in this session"));
        // Repeating a request is always safe
        Optional<InterviewAttempt> existing = recorder.findAttempt(questionId, answer);
        if (existing.isPresent()) return result(session, question, existing.get(), true);

        List<Map<String, Object>> chunks = requireMaterial(question.getConceptId(), question.getConceptName());
        List<StudentLearningMemory> open = memoryService.getOpenMisconceptions(userId, question.getConceptId());
        InterviewEvaluation evaluation = aiServiceClient.evaluateInterviewAnswer(Map.of(
                "conceptName", question.getConceptName(),
                "questionPrompt", question.getPromptText(),
                "difficulty", question.getDifficulty().name(),
                "studentAnswer", answer,
                "expectedKeyPoints", question.getExpectedKeyPoints(),
                "chunks", forAi(chunks),
                "openMisconceptions", open.stream().map(m -> Map.of(
                        "id", m.getId(), "claim", m.getClaim(), "sourceQuote", m.getEvidenceQuote())).toList()));
        Map<String, String> contents = contents(chunks);
        if (!isSound(evaluation, contents, open.stream().map(StudentLearningMemory::getId).collect(Collectors.toSet()))) {
            log.error("The AI service returned an inconsistent evaluation for question {}", questionId);
            throw new DependencyException(HttpStatus.BAD_GATEWAY,
                    "The answer checker gave an unusable answer. Nothing was recorded; please try again.");
        }

        InterviewRecorder.Recorded recorded = store(question, userId, answer, evaluation, SourcePassages.copied(
                evaluation.sentences().stream().map(InterviewEvaluation.Sentence::sentence).toList(), contents.values()));
        InterviewAttempt attempt = recorded.attempt();
        log.info("Interview answer {} to question {}: {} points, counted {}, {} contradiction(s)", attempt.getId(), questionId,
                evaluation.rubricScore(), attempt.isBktCounted(), evaluation.contradictedCount());
        // Practice leaves the mastery alone, but it can reveal or settle a misconception
        boolean changed = attempt.isBktCounted() || evaluation.contradictedCount() > 0
                || !attempt.getEvaluation().resolvedMisconceptions().isEmpty();
        if (changed && !recorded.replayed()) updateReadiness(session, attempt);
        return result(session, question, attempt, recorded.replayed());
    }

    private InterviewRecorder.Recorded store(
            InterviewQuestion question, String userId, String answer, InterviewEvaluation evaluation, Set<String> copied) {
        try {
            return recorder.record(question, userId, answer, evaluation, copied);
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("This answer is being submitted twice at the same time; please try again");
        } catch (DataAccessException | TransactionException e) {
            log.error("Could not store the answer to question {}: {}", question.getId(), e.getClass().getSimpleName());
            throw new DependencyException(HttpStatus.SERVICE_UNAVAILABLE,
                    "The result could not be saved. Please try again; an answer never counts twice.");
        }
    }

    /** The answer is stored already, so it must not fail because of this. */
    private void updateReadiness(InterviewSession session, InterviewAttempt attempt) {
        try {
            Double now = readinessService.assess(session.getUserId(), session.getRoleId(), null).overallReadinessPct();
            if (now == null) return;
            Double before = sessions.findById(session.getId()).map(InterviewSession::getCurrentReadinessPct).orElse(null);
            recorder.recordReadiness(session.getId(), attempt.getId(), now,
                    InterviewReadinessService.oneDecimal(before == null ? now : now - before));
        } catch (DataAccessException | TransactionException e) {
            log.error("Could not update the readiness of session {}: {}", session.getId(), e.getClass().getSimpleName());
        }
    }

    private AnswerResult result(InterviewSession session, InterviewQuestion question, InterviewAttempt attempt, boolean replayed) {
        InterviewSession current = sessions.findById(session.getId()).orElse(session);
        List<InterviewAttempt> given = attempts.findBySessionIdOrderBySubmittedAtAsc(session.getId());
        Attempt stored = view(given.stream().filter(a -> a.getId().equals(attempt.getId())).findFirst().orElse(attempt));
        return new AnswerResult(stored, view(List.of(question), given, session.getUserId()).get(0),
                current.getCurrentReadinessPct(), stored.readinessDelta(), current.getStatus(), replayed);
    }

    // --- study goal -------------------------------------------------------------------------------

    /** Turns what the session showed into a goal with a plan, which the student approves like any other. */
    public GoalLink convertToGoal(String userId, UUID sessionId, ConvertToGoal request) {
        InterviewSession session = requireSession(userId, sessionId);
        int days = between(request.deadlineDays(), 14, 1, 90, "deadlineDays");
        int minutes = between(request.dailyMinutes(), 60, 15, 480, "dailyMinutes");
        List<String> chosen = conceptIds(request.conceptIds(), 20);
        List<String> targets = chosen.isEmpty() ? weakestConcepts(session) : findConcepts(chosen).stream().map(Concept::id).toList();
        if (targets.isEmpty()) throw new ConflictException("There is no gap to plan for: every concept of this role is mastered");

        RoleProfile role = roles.get(session.getRoleId());
        String title = "Interview prep: " + role.title() + (session.getTargetCompany() == null ? "" : " at " + session.getTargetCompany());
        // The key makes a repeated request return the goal that exists already.
        Map<String, Object> view = workflowEngine.startGoalWorkflow(userId, title,
                "Gaps from a mock interview, prerequisites first.", null, LocalDate.now().plusDays(days), minutes, targets,
                "interview-" + sessionId);
        LearningWorkflow workflow = (LearningWorkflow) view.get("workflow");
        if (workflow.getPlanId() == null) {
            throw new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "The plan could not be made. Please try again later.");
        }
        boolean existing = session.getLinkedGoalId() != null;
        if (!workflow.getGoalId().equals(session.getLinkedGoalId())) recorder.linkGoal(sessionId, workflow.getGoalId());
        return new GoalLink(workflow.getGoalId(), workflow.getPlanId(), workflow.getId(), title, targets,
                ((Collection<?>) view.get("planItems")).size(), existing);
    }

    /** Concepts that went wrong in this session, then the most important gaps; those with material to study first. */
    private List<String> weakestConcepts(InterviewSession session) {
        Map<UUID, String> conceptOf = questions.findBySessionIdOrderBySequenceOrderAsc(session.getId()).stream()
                .collect(Collectors.toMap(InterviewQuestion::getId, InterviewQuestion::getConceptId));
        Stream<String> failed = attempts.findBySessionIdOrderBySubmittedAtAsc(session.getId()).stream()
                .filter(a -> a.isBktCounted() && (a.getRubricBand() == RubricBand.MISCONCEPTION
                        || a.getRubricBand() == RubricBand.NEEDS_IMPROVEMENT))
                .map(a -> conceptOf.get(a.getQuestionId()));
        Stream<String> gaps = readinessService.assess(session.getUserId(), session.getRoleId(), null).gaps().stream()
                .sorted(Comparator.comparing(RoleReadiness.Gap::hasMaterial).reversed()) // stable: keeps their order
                .map(RoleReadiness.Gap::conceptId);
        return Stream.concat(failed, gaps).filter(Objects::nonNull).distinct().limit(GOAL_CONCEPTS).toList();
    }

    // --- material ---------------------------------------------------------------------------------

    private record Concept(String id, String name, String domain) {}

    /** @throws IllegalArgumentException if one does not exist */
    private List<Concept> findConcepts(List<String> ids) {
        Map<String, Concept> found = neo4jClient.query("""
                MATCH (c:Concept)
                WHERE c.id IN $ids AND coalesce(c.status, 'VERIFIED') = 'VERIFIED'
                RETURN c.id AS id, c.name AS name, coalesce(c.domain, 'General') AS domain
                """)
                .bind(ids).to("ids")
                .fetch().all().stream()
                .map(r -> new Concept(String.valueOf(r.get("id")), String.valueOf(r.get("name")), String.valueOf(r.get("domain"))))
                .collect(Collectors.toMap(Concept::id, c -> c, (a, b) -> a));
        List<String> unknown = ids.stream().filter(id -> !found.containsKey(id)).toList();
        if (!unknown.isEmpty()) throw new IllegalArgumentException("Unknown concepts: " + String.join(", ", unknown));
        return ids.stream().map(found::get).toList();
    }

    private List<Map<String, Object>> requireMaterial(String conceptId, String conceptName) {
        List<Map<String, Object>> chunks = SourcePassages.find(neo4jClient, conceptId, MAX_CHUNKS);
        if (chunks.isEmpty()) {
            throw new ConflictException("No uploaded material covers " + conceptName + " yet, so there is nothing to check answers against");
        }
        return chunks;
    }

    private static List<Map<String, Object>> forAi(List<Map<String, Object>> chunks) {
        return chunks.stream().map(c -> {
            Map<String, Object> chunk = new HashMap<>(); // resource and page can be null
            chunk.put("chunkId", c.get("chunk_id"));
            chunk.put("content", c.get("content"));
            chunk.put("resourceId", c.get("resource_id"));
            chunk.put("resourceTitle", c.get("resource_title"));
            chunk.put("pageNumber", c.get("page_number"));
            return chunk;
        }).toList();
    }

    private static Map<String, String> contents(List<Map<String, Object>> chunks) {
        return chunks.stream().collect(Collectors.toMap(c -> (String) c.get("chunk_id"), c -> (String) c.get("content")));
    }

    // --- checks -----------------------------------------------------------------------------------

    static boolean isSound(GeneratedQuestions generated, Map<String, String> contents) {
        return generated != null && generated.questions() != null && generated.questions().stream().allMatch(q ->
                q.difficulty() != null && q.questionType() != null && q.generationMode() != null
                        && q.prompt() != null && !q.prompt().isBlank()
                        && q.expectedKeyPoints() != null && !q.expectedKeyPoints().isEmpty()
                        && q.expectedKeyPoints().stream().noneMatch(p -> p == null || p.isBlank())
                        && q.citations() != null && !q.citations().isEmpty()
                        && q.citations().stream().allMatch(e -> isQuote(e, contents)));
    }

    /** Whether the verdicts are complete and every quote really is in the passage it refers to. */
    static boolean isSound(InterviewEvaluation e, Map<String, String> contents, Set<String> openMisconceptions) {
        if (e == null || e.rubricBand() == null || e.rubricScore() < 0 || e.rubricScore() > 100 || e.feedback() == null
                || e.sentences() == null || e.keyPoints() == null || e.keyPoints().size() != e.pointsTotal()) {
            return false;
        }
        long contradicted = e.sentences().stream().filter(s -> s.classification() == Classification.CONTRADICTED).count();
        return contradicted == e.contradictedCount()
                && e.sentences().stream().allMatch(s -> s.sentence() != null && s.classification() != null
                        && s.supportingEvidence() != null && s.counterEvidence() != null
                        && (s.repeatsMisconceptionId() == null || openMisconceptions.contains(s.repeatsMisconceptionId()))
                        && (s.classification() != Classification.SUPPORTED || !s.supportingEvidence().isEmpty())
                        && (s.classification() != Classification.CONTRADICTED
                            || (!s.counterEvidence().isEmpty() && s.misconception() != null)))
                && e.keyPoints().stream().allMatch(k -> k.point() != null && k.status() != null)
                && Stream.concat(
                        e.keyPoints().stream().map(InterviewEvaluation.KeyPoint::source).filter(Objects::nonNull),
                        e.sentences().stream().flatMap(s -> Stream.concat(s.supportingEvidence().stream(), s.counterEvidence().stream())))
                .allMatch(q -> isQuote(q, contents));
    }

    private static boolean isQuote(Evidence e, Map<String, String> contents) {
        return e != null && e.quote() != null && !e.quote().isBlank() && e.chunkId() != null
                && contents.getOrDefault(e.chunkId(), "").contains(e.quote());
    }

    private static int between(Integer value, int fallback, int min, int max, String name) {
        int result = value == null ? fallback : value;
        if (result < min || result > max) throw new IllegalArgumentException(name + " has to be between " + min + " and " + max);
        return result;
    }

    private static String company(String name) {
        if (name == null || name.isBlank()) return null;
        String clean = name.trim().replaceAll("\\s+", " ");
        if (clean.length() > MAX_COMPANY_CHARS) throw new IllegalArgumentException("targetCompany is longer than " + MAX_COMPANY_CHARS + " characters");
        return clean;
    }

    private static List<String> conceptIds(List<String> ids, int max) {
        if (ids == null) return List.of();
        if (ids.stream().anyMatch(id -> id == null || id.isBlank() || id.contains(","))) { // goals store them comma-separated
            throw new IllegalArgumentException("Concept ids must not be empty");
        }
        List<String> distinct = ids.stream().map(String::trim).distinct().toList();
        if (distinct.size() > max) throw new IllegalArgumentException("Choose at most " + max + " concepts");
        return distinct;
    }

    // --- views ------------------------------------------------------------------------------------

    private Session view(InterviewSession s, List<InterviewQuestion> asked, Set<UUID> answered, List<Question> details) {
        return new Session(s.getId(), s.getRoleId(), roles.get(s.getRoleId()).title(), s.getTargetCompany(), s.getFocusArea(),
                s.getFocusConceptIds(), s.getQuestionCount(), s.getStatus(), s.getInitialReadinessPct(), s.getCurrentReadinessPct(),
                s.getLinkedGoalId(), s.getCreatedAt(), s.getUpdatedAt(), answered.size(), asked.size(), details);
    }

    private List<Question> view(List<InterviewQuestion> asked, List<InterviewAttempt> given, String userId) {
        if (asked.isEmpty()) return List.of();
        Map<String, ConceptLearningState> states = cognitiveStateService.findStates(userId);
        Map<UUID, List<Attempt>> byQuestion = given.stream()
                .collect(Collectors.groupingBy(InterviewAttempt::getQuestionId, Collectors.mapping(InterviewPrepService::view, Collectors.toList())));
        return asked.stream().map(q -> {
            List<Attempt> own = byQuestion.getOrDefault(q.getId(), List.of());
            ConceptLearningState state = states.getOrDefault(q.getConceptId(), ConceptLearningState.UNKNOWN);
            return new Question(q.getId(), q.getConceptId(), q.getConceptName(), q.getDomain(), q.getDifficulty(), q.getQuestionType(),
                    q.getPromptText(), q.getGenerationMode(), q.getSequenceOrder(),
                    state.learningState() == ConceptLearningState.Status.REVIEWED ? InterviewReadinessService.wholePct(state.pMastery()) : null,
                    q.getExpectedKeyPoints().size(),
                    own.isEmpty() ? null : q.getExpectedKeyPoints(),
                    own.isEmpty() ? sourcesOnly(q.getSourceCitations()) : q.getSourceCitations(), own);
        }).toList();
    }

    /** Which pages the question is about, without giving the answer away. */
    private static List<Evidence> sourcesOnly(List<Evidence> citations) {
        return citations.stream().map(e -> new Evidence(e.chunkId(), e.resourceId(), e.resourceTitle(), e.pageNumber(), null, null))
                .distinct().toList();
    }

    private static Attempt view(InterviewAttempt a) {
        return new Attempt(a.getId(), a.getQuestionId(), a.getStudentAnswer(), a.getEvaluation(), a.isBktCounted(), a.getBktReason(),
                a.getMasteryBefore(), a.getMasteryAfter(), a.getReadinessDelta(), a.getSubmittedAt());
    }

    /** High-yield last-minute revision sheet grounded in the learner's role gaps and uploaded notes. */
    public Map<String, Object> getRoleCheatSheet(String userId, String roleId) {
        RoleProfile role = roles.get(roleId);
        RoleReadiness readiness = getReadiness(userId, roleId, null);

        List<String> gapIds = readiness.gaps().stream()
                .filter(RoleReadiness.Gap::hasMaterial)
                .map(RoleReadiness.Gap::conceptId)
                .limit(8)
                .toList();

        List<Map<String, Object>> highYield = new ArrayList<>();
        if (!gapIds.isEmpty()) {
            Collection<Map<String, Object>> rows = neo4jClient.query("""
                    MATCH (c:Concept)
                    WHERE c.id IN $ids
                    OPTIONAL MATCH (ch:Chunk)-[:MENTIONS]->(c)
                    OPTIONAL MATCH (r:Resource {id: ch.resourceId})
                    WITH c,
                         collect(DISTINCT CASE WHEN ch IS NOT NULL THEN {
                             content: left(ch.content, 220),
                             title: coalesce(r.title, 'Uploaded Notes'),
                             page: coalesce(ch.pageNumber, 1)
                         } END)[0] AS topChunk
                    RETURN c.id AS conceptId,
                           c.name AS conceptName,
                           coalesce(c.domain, 'General') AS domain,
                           coalesce(c.description, '') AS description,
                           topChunk
                    """)
                    .bind(gapIds).to("ids")
                    .fetch()
                    .all();

            Map<String, RoleReadiness.Gap> gapMap = readiness.gaps().stream()
                    .collect(Collectors.toMap(RoleReadiness.Gap::conceptId, g -> g, (a, b) -> a));

            for (Map<String, Object> r : rows) {
                String cid = String.valueOf(r.get("conceptId"));
                String cname = String.valueOf(r.get("conceptName"));
                RoleReadiness.Gap g = gapMap.get(cid);
                String desc = String.valueOf(r.getOrDefault("description", "")).trim();
                @SuppressWarnings("unchecked")
                Map<String, Object> topChunk = (Map<String, Object>) r.get("topChunk");
                String takeaway = !desc.isBlank() ? desc
                        : (topChunk != null ? String.valueOf(topChunk.get("content")) : "Review core mechanism and trade-offs.");

                Map<String, Object> item = new LinkedHashMap<>();
                item.put("conceptId", cid);
                item.put("conceptName", cname);
                item.put("domain", r.get("domain"));
                item.put("masteryPct", g != null ? g.masteryPct() : null);
                item.put("reason", g != null ? g.priorityReason() : "High-yield role topic");
                item.put("keyTakeaway", takeaway);
                item.put("sourceTitle", topChunk != null ? topChunk.get("title") : null);
                item.put("sourcePage", topChunk != null ? topChunk.get("page") : null);
                item.put("quickPrompt", "Explain " + cname + " in 60 seconds: definition, how it works, and 1 trade-off.");
                item.put("hasMaterial", g != null && g.hasMaterial());
                highYield.add(item);
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("roleId", role.roleId());
        out.put("roleTitle", role.title());
        out.put("typicalRounds", role.typicalInterviewRounds());
        out.put("overallReadinessPct", readiness.overallReadinessPct());
        out.put("highYieldItems", highYield);
        return out;
    }
}

package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.auth.CurrentUser;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.service.LearningMemoryService;
import com.project.knowledgegraph.intelligence.service.SourcePassages;
import com.project.knowledgegraph.placement.domain.AdaptiveInterview;
import com.project.knowledgegraph.placement.domain.AdaptiveInterview.Status;
import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.FollowUpAction;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.domain.PlacementProject;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.dto.InterviewTask.Grounding;
import com.project.knowledgegraph.placement.dto.InterviewTask.Offer;
import com.project.knowledgegraph.placement.dto.PlacementViews;
import com.project.knowledgegraph.placement.dto.PlacementViews.StartInterview;
import com.project.knowledgegraph.placement.repository.AdaptiveInterviewRepository;
import com.project.knowledgegraph.placement.repository.AdaptiveTurnRepository;
import com.project.knowledgegraph.placement.repository.CompetencyEvidenceRepository;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Entry;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Profile;
import com.project.knowledgegraph.placement.service.InterviewConductor.Decision;
import com.project.knowledgegraph.placement.service.InterviewConductor.Finish;
import com.project.knowledgegraph.placement.service.InterviewConductor.FollowUp;
import com.project.knowledgegraph.placement.service.InterviewConductor.NewQuestion;
import com.project.knowledgegraph.placement.service.InterviewConductor.Opening;
import com.project.knowledgegraph.placement.service.InterviewConductor.Situation;
import com.project.knowledgegraph.placement.service.InterviewConductor.Subject;
import com.project.knowledgegraph.placement.service.PreparationPlanner.ConceptInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.neo4j.core.Neo4jClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Conducts adaptive interviews: stores an answer, asks {@link InterviewConductor} what comes next, and lets the AI
 * service find the words. Calls to the AI service happen between transactions, never inside of one.
 */
@Service
public class AdaptiveInterviewService {

    public static final int MAX_ANSWER_CHARS = 8000;
    public static final int MAX_CODE_CHARS = 20_000;
    private static final int CHUNKS = 6;
    private static final int CONCEPTS = 5;
    private static final int MAX_SUBJECTS = 6;
    private static final int MAX_OFFERS = 6;
    private static final int UNRESOLVED = 10;
    /** After this time a task may come again. It is then practice, and no new evidence. */
    private static final Duration TASK_REST = Duration.ofDays(45);

    private static final Logger log = LoggerFactory.getLogger(AdaptiveInterviewService.class);

    private final OpportunityService opportunities;
    private final ProjectService projects;
    private final CompetencyProfiles profiles;
    private final AdaptiveInterviewRepository interviews;
    private final AdaptiveTurnRepository turns;
    private final CompetencyEvidenceRepository evidence;
    private final AdaptiveInterviewRecorder recorder;
    private final PreparationPlanService planService;
    private final PlacementAi ai;
    private final LearningMemoryService memoryService;
    private final Neo4jClient neo4jClient;

    public AdaptiveInterviewService(OpportunityService opportunities, ProjectService projects, CompetencyProfiles profiles, AdaptiveInterviewRepository interviews,
                                    AdaptiveTurnRepository turns, CompetencyEvidenceRepository evidence, AdaptiveInterviewRecorder recorder, PreparationPlanService planService,
                                    PlacementAi ai, LearningMemoryService memoryService, Neo4jClient neo4jClient) {
        this.opportunities = opportunities;
        this.projects = projects;
        this.profiles = profiles;
        this.interviews = interviews;
        this.turns = turns;
        this.evidence = evidence;
        this.recorder = recorder;
        this.planService = planService;
        this.ai = ai;
        this.memoryService = memoryService;
        this.neo4jClient = neo4jClient;
    }

    // --- start --------------------------------------------------------------------------------------------

    public PlacementViews.Interview start(String userId, UUID opportunityId, StartInterview request) {
        PlacementOpportunity opportunity = opportunities.require(userId, opportunityId);
        InterviewMode mode = request.mode();
        if (mode == null) throw new IllegalArgumentException("mode is required");
        int minutes = between(request.minutes(), mode.minutes(), 10, 120, "minutes");
        int questions = between(request.maxQuestions(), mode.maxTurns(), 2, 20, "maxQuestions");
        Profile profile = profiles.require(opportunity);
        List<String> subjects = subjects(profile, mode, request.competencyIds());
        if (request.projectId() != null) projects.require(userId, request.projectId());
        UUID projectId = mode != InterviewMode.PROJECT ? null : request.projectId() != null ? request.projectId()
                : projects.latest(userId).map(PlacementProject::getId).orElseThrow(() -> new ConflictException("A project interview needs one of your projects. Describe it first"));
        if (interviews.findFirstByOpportunityIdAndStatus(opportunityId, Status.ACTIVE).isPresent()) {
            throw new ConflictException("Another interview for this job is still open. Continue or end it first");
        }

        AdaptiveInterview interview = new AdaptiveInterview(userId, opportunityId, mode, subjects, projectId, profile.target(), minutes, questions);
        Decision decision = InterviewConductor.decide(situation(interview, profile, List.of()));
        if (!(decision instanceof NewQuestion next)) throw new ConflictException(((Finish) decision).reason());
        Found found = findTask(interview, profile, next.openings());
        if (found.task() == null) throw new ConflictException(found.limitation());
        AdaptiveTurn first = AdaptiveTurn.opening(interview, 1, found.task(), found.reason(), found.revisits());
        recorder.start(interview, first);
        log.info("Interview {} ({}) started about {}", interview.getId(), mode, subjects);
        return view(interview, List.of(first), null);
    }

    /** What the interview is about: the chosen competencies, or the most important ones for the job that this kind of round can show. */
    private static List<String> subjects(Profile profile, InterviewMode mode, List<String> chosen) {
        List<Entry> possible = profile.entries().stream().filter(e -> e.competency().modes().contains(mode)).toList();
        if (chosen != null && !chosen.isEmpty()) {
            List<String> ids = possible.stream().map(e -> e.competency().id()).filter(chosen::contains).limit(MAX_SUBJECTS).toList();
            if (ids.size() != new java.util.HashSet<>(chosen).size()) {
                throw new IllegalArgumentException("Choose at most " + MAX_SUBJECTS + " competencies of this job that a round of this kind can ask about");
            }
            return ids;
        }
        if (possible.isEmpty()) throw new ConflictException("Nothing that this job asks for is tested in a round of the kind \"" + mode.label() + "\"");
        // Within the same importance, what is known least comes first
        return possible.stream().sorted(Comparator.comparing(Entry::importance).thenComparingDouble(e -> e.estimate().confidence()))
                .limit(MAX_SUBJECTS).map(e -> e.competency().id()).toList();
    }

    // --- answer -------------------------------------------------------------------------------------------

    public PlacementViews.Interview answer(String userId, UUID interviewId, PlacementViews.Answer request) {
        String answer = text(request.answer(), MAX_ANSWER_CHARS, "answer");
        String code = text(request.code(), MAX_CODE_CHARS, "code");
        if (answer.isBlank() && code.isBlank()) throw new IllegalArgumentException("answer is required");
        if (!code.isBlank() && request.language() == null) throw new IllegalArgumentException("language is required with code");

        AdaptiveInterview interview = require(userId, interviewId);
        List<AdaptiveTurn> asked = turns.findByInterviewIdOrderByPositionAsc(interviewId);
        AdaptiveTurn turn = asked.stream().filter(t -> t.getId().equals(request.turnId())).findFirst().orElseThrow(() -> new ResourceNotFoundException("Question not found in this interview"));
        if (turn.answered()) { // repeating a request is safe
            if (answer.equals(turn.getAnswer()) && code.equals(Objects.requireNonNullElse(turn.getCode(), ""))) return view(interview, asked, null);
            throw new ConflictException("This question was answered already");
        }
        if (interview.getStatus() != Status.ACTIVE) throw new ConflictException("This interview has ended");

        InterviewTask task = turn.getTask();
        Material material = task.grounding() == Grounding.MATERIAL ? material(task.conceptId()) : Material.NONE;
        AnswerEvaluation evaluation = ai.evaluate(evaluationRequest(interview, turn, answer, code, request.language(), material), task, answer, material.contents());
        store(() -> recorder.answer(turn.getId(), userId, answer, code.isBlank() ? null : code, request.language(), evaluation));
        log.info("Answer {} of interview {}: {}", turn.getPosition(), interviewId, evaluation.verdict());
        try {
            return advance(interview, false);
        } catch (DependencyException | DataAccessException | TransactionException e) {
            // The answer is safe. The next question can be asked for again.
            log.error("Interview {} could not go on: {}", interviewId, e.getClass().getSimpleName());
            return view(require(userId, interviewId), turns.findByInterviewIdOrderByPositionAsc(interviewId), "Your answer is saved, but the next question is not available yet. Please try again.");
        }
    }

    private Map<String, Object> evaluationRequest(AdaptiveInterview interview, AdaptiveTurn turn, String answer, String code, String language, Material material) {
        InterviewTask task = turn.getTask();
        Map<String, Object> body = new HashMap<>(Map.of("task", task, "answer", answer, "chunks", material.chunks()));
        if (!code.isBlank()) body.putAll(Map.of("code", code, "language", language));
        if (turn.getCriterionId() != null) body.put("focus", turn.getCriterionId());
        if (task.conceptId() != null) {
            body.put("openMisconceptions", memoryService.getOpenMisconceptions(interview.getUserId(), task.conceptId()).stream()
                    .filter(m -> m.getClaim() != null && m.getEvidenceQuote() != null)
                    .map((StudentLearningMemory m) -> Map.of("id", m.getId(), "claim", m.getClaim(), "sourceQuote", m.getEvidenceQuote())).toList());
        }
        if (interview.getProjectId() != null) projects.find(interview.getProjectId()).ifPresent(p -> body.put("project", PlacementAi.project(p)));
        return body;
    }

    /** Asks the next question after a failure. Does nothing if one is waiting for an answer. */
    public PlacementViews.Interview proceed(String userId, UUID interviewId) {
        AdaptiveInterview interview = require(userId, interviewId);
        List<AdaptiveTurn> asked = turns.findByInterviewIdOrderByPositionAsc(interviewId);
        boolean waiting = interview.getStatus() == Status.ACTIVE && asked.get(asked.size() - 1).answered();
        return waiting ? advance(interview, false) : view(interview, asked, null);
    }

    /** Ends the interview now. What was answered counts. */
    public PlacementViews.Interview complete(String userId, UUID interviewId) {
        AdaptiveInterview interview = require(userId, interviewId);
        return interview.getStatus() == Status.ACTIVE ? advance(interview, true) : view(interview, turns.findByInterviewIdOrderByPositionAsc(interviewId), null);
    }

    /** Runs a program on the visible examples. Nothing is stored. */
    public AnswerEvaluation.Execution run(String userId, UUID interviewId, PlacementViews.RunCode request) {
        AdaptiveInterview interview = require(userId, interviewId);
        AdaptiveTurn turn = turns.findById(Objects.requireNonNull(request.turnId(), "turnId is required")).filter(t -> t.getInterviewId().equals(interview.getId()))
                .orElseThrow(() -> new ResourceNotFoundException("Question not found in this interview"));
        String code = text(request.code(), MAX_CODE_CHARS, "code");
        if (code.isBlank() || request.language() == null) throw new IllegalArgumentException("code and language are required");
        if (turn.getTask().coding() == null) throw new ConflictException("This question has no program to run");
        return ai.run(turn.getTask().taskKey(), code, request.language());
    }

    // --- what comes next ----------------------------------------------------------------------------------

    private PlacementViews.Interview advance(AdaptiveInterview interview, boolean endNow) {
        AdaptiveInterview current = require(interview.getUserId(), interview.getId());
        List<AdaptiveTurn> asked = turns.findByInterviewIdOrderByPositionAsc(current.getId());
        if (current.getStatus() != Status.ACTIVE) return view(current, asked, null);
        PlacementOpportunity opportunity = opportunities.require(current.getUserId(), current.getOpportunityId());
        Profile profile = profiles.require(opportunity);
        List<AdaptiveTurn> answered = asked.stream().filter(AdaptiveTurn::answered).toList();
        if (endNow) return finish(current, opportunity, profile, answered, answered.isEmpty() ? "You ended the interview before the first answer." : "You ended the interview.");

        AdaptiveTurn last = asked.get(asked.size() - 1);
        if (!last.answered()) return view(current, asked, null);
        Decision decision = InterviewConductor.decide(situation(current, profile, asked));
        if (decision instanceof FollowUp f) {
            List<AdaptiveTurn> thread = InterviewConductor.thread(asked, last.getThreadId());
            InterviewTask.FollowUp worded = word(thread, f);
            store(() -> recorder.ask(current.getId(), current.getUserId(), last.getId(),
                    position -> AdaptiveTurn.followUp(current, position, thread.get(0), f.action(), worded.type(), f.criterionId(), worded.prompt(), f.reason())));
        } else if (decision instanceof NewQuestion next) {
            close(current, profile, last);
            // What the thread just showed is part of the picture for the next question
            Found found = findTask(current, profiles.require(opportunity), next.openings());
            if (found.task() == null) return finish(current, opportunity, profile, answered, found.limitation());
            store(() -> recorder.ask(current.getId(), current.getUserId(), last.getId(), position -> AdaptiveTurn.opening(current, position, found.task(), found.reason(), found.revisits())));
        } else {
            return finish(current, opportunity, profile, answered, ((Finish) decision).reason());
        }
        return view(require(current.getUserId(), current.getId()), turns.findByInterviewIdOrderByPositionAsc(current.getId()), null);
    }

    private PlacementViews.Interview finish(AdaptiveInterview interview, PlacementOpportunity opportunity, Profile profile, List<AdaptiveTurn> answered, String reason) {
        InterviewConductor.threads(answered).forEach(t -> close(interview, profile, t.get(0)));
        store(() -> recorder.end(interview.getId(), interview.getUserId(), answered.isEmpty() ? Status.ABANDONED : Status.COMPLETED, reason));
        if (!answered.isEmpty()) {
            try {
                List<String> done = planService.completedByInterview(opportunity, interview.getMode(), answered.stream().map(t -> t.getTask().competencyId()).collect(Collectors.toSet()), answered.size());
                planService.refresh(opportunity, "After your interview (" + interview.getMode().label() + ")", done);
            } catch (DataAccessException | TransactionException e) { // the evidence is stored; the plan can be refreshed any time
                log.error("The plan of {} could not be refreshed: {}", opportunity.getId(), e.getClass().getSimpleName());
            }
        }
        return view(require(interview.getUserId(), interview.getId()), turns.findByInterviewIdOrderByPositionAsc(interview.getId()), null);
    }

    private void close(AdaptiveInterview interview, Profile profile, AdaptiveTurn anyOfThread) {
        AdaptiveTurn opening = turns.findById(anyOfThread.getThreadId()).orElseThrow();
        if (opening.getClosingNote() != null) return;
        Set<Dimension> abilities = profile.entry(opening.getTask().competencyId()).map(e -> Set.copyOf(e.competency().dimensions()))
                .orElseGet(() -> opening.getTask().criteria().stream().map(InterviewTask.Criterion::dimension).collect(Collectors.toSet())); // analysed again in the meantime
        boolean copied = opening.getTask().grounding() == Grounding.MATERIAL && opening.getAnswer() != null && isCopied(opening.getAnswer(), material(opening.getTask().conceptId()).contents().values());
        store(() -> recorder.closeThread(interview, opening.getThreadId(), abilities, copied));
    }

    static boolean isCopied(String answer, Collection<String> shown) {
        List<String> sentences = java.util.Arrays.stream(answer.split("(?<=[.!?])\\s+|\\n+")).filter(s -> !s.isBlank()).toList();
        return !sentences.isEmpty() && SourcePassages.copied(sentences, shown).size() * 2 > sentences.size();
    }

    /** The words of a follow-up. Without the AI service the prepared question is used, so an interview never stops in the middle of a subject. */
    private InterviewTask.FollowUp word(List<AdaptiveTurn> thread, FollowUp f) {
        InterviewTask task = thread.get(0).getTask();
        try {
            return ai.followUp(task, f.action(), f.criterionId(), f.sentence(), Objects.requireNonNullElse(thread.get(thread.size() - 1).getAnswer(), ""), thread.stream().map(AdaptiveTurn::getPrompt).toList());
        } catch (DependencyException | IllegalArgumentException e) {
            String prompt = f.action() == FollowUpAction.COUNTEREXAMPLE ? "You said: \"" + f.sentence() + "\" Is there a case in which this does not hold?"
                    : task.criteria().stream().filter(c -> c.id().equals(f.criterionId())).findFirst().map(InterviewTask.Criterion::probe).orElseThrow(() -> e);
            return new InterviewTask.FollowUp(prompt, f.action().name(), f.reason(), "RULES");
        }
    }

    private Situation situation(AdaptiveInterview interview, Profile profile, List<AdaptiveTurn> asked) {
        List<Subject> subjects = interview.getCompetencyIds().stream().map(profile::entry).flatMap(java.util.Optional::stream)
                .map(e -> new Subject(e.competency().id(), e.competency().name(), e.competency().dimensions(), e.estimate())).toList();
        return new Situation(interview.getMode(), interview.getTargetLevel(), subjects, asked, interview.getMaxTurns(), interview.deadline(), Instant.now());
    }

    // --- tasks --------------------------------------------------------------------------------------------

    private record Found(InterviewTask task, String reason, boolean revisits, String limitation) {}

    /** The first opening that there is a task for. Everything asked before is excluded, in every interview of the student. */
    private Found findTask(AdaptiveInterview interview, Profile profile, List<Opening> openings) {
        List<AdaptiveTurn> history = turns.findTop400ByUserIdOrderByAskedAtDesc(interview.getUserId());
        Instant rested = Instant.now().minus(TASK_REST);
        List<String> usedTasks = history.stream().filter(t -> t.opens() && t.getAskedAt().isAfter(rested)).map(t -> t.getTask().taskKey()).distinct().toList();
        List<String> usedPrompts = history.stream().filter(t -> t.getAskedAt().isAfter(rested)).map(AdaptiveTurn::getPrompt).distinct().limit(300).toList();
        Map<String, Object> project = interview.getProjectId() == null ? null : projects.find(interview.getProjectId()).map(PlacementAi::project).orElse(null);
        List<String> limitations = new ArrayList<>();
        for (Opening o : openings.stream().limit(MAX_OFFERS).toList()) {
            Entry entry = profile.entry(o.competencyId()).orElse(null);
            if (entry == null) continue;
            Map<String, String> contents = new HashMap<>();
            Map<String, Object> body = new HashMap<>(Map.of(
                    "mode", interview.getMode(), "competencyId", o.competencyId(), "difficulty", o.level(), "concepts", concepts(interview.getMode(), entry, contents),
                    "excludeTasks", usedTasks, "excludePrompts", usedPrompts, "unresolved", unresolved(history, interview.getId(), o.competencyId()),
                    "roleTitle", profile.opportunity().getTitle()));
            body.put("competencyName", entry.competency().name());
            if (o.dimension() != null) body.put("dimension", o.dimension());
            if (project != null) body.put("project", project);
            if (profile.opportunity().getCompany() != null) body.put("company", profile.opportunity().getCompany());
            Offer offer = ai.nextTask(body, contents);
            if (offer.task() != null) {
                return new Found(offer.task(), offer.revisits() ? "You could not explain this in an earlier interview, so it comes back in a different form." : o.reason(), offer.revisits(), null);
            }
            limitations.add(offer.limitation());
        }
        return new Found(null, null, false, limitations.isEmpty() ? "There is no further question for this interview." : limitations.get(0));
    }

    /** The concepts of a competency with passages, those with an open misconception or a weak result first */
    private List<Map<String, Object>> concepts(InterviewMode mode, Entry entry, Map<String, String> contents) {
        Set<String> uncertain = entry.competency().concepts().stream().filter(c -> c.uncertain()).map(c -> c.conceptId()).collect(Collectors.toSet());
        Map<String, String> domains = entry.competency().concepts().stream().filter(c -> c.domain() != null).collect(Collectors.toMap(c -> c.conceptId(), c -> c.domain(), (a, b) -> a));
        return entry.concepts().stream().filter(c -> !uncertain.contains(c.id()))
                .sorted(Comparator.comparing((ConceptInfo c) -> !c.hasMaterial()).thenComparing(c -> -c.openMisconceptions()).thenComparing(c -> c.mastery() == null ? 0.2 : c.mastery()))
                .limit(CONCEPTS).map(c -> {
                    Map<String, Object> concept = new HashMap<>(Map.of("id", c.id(), "name", c.name()));
                    if (domains.containsKey(c.id())) concept.put("domain", domains.get(c.id()));
                    if (mode == InterviewMode.FUNDAMENTALS && c.hasMaterial()) {
                        Material material = material(c.id());
                        concept.put("chunks", material.chunks());
                        contents.putAll(material.contents());
                    }
                    return concept;
                }).toList();
    }

    /** What was missing in earlier interviews and has not been shown since */
    static List<Map<String, String>> unresolved(List<AdaptiveTurn> history, UUID current, String competencyId) {
        Map<String, Map<String, String>> open = new LinkedHashMap<>();
        Map<UUID, List<AdaptiveTurn>> threads = history.stream().filter(t -> !t.getInterviewId().equals(current) && t.getTask().competencyId().equals(competencyId))
                .collect(Collectors.groupingBy(AdaptiveTurn::getThreadId, LinkedHashMap::new, Collectors.toList())); // newest first
        Set<String> settled = new java.util.HashSet<>();
        for (List<AdaptiveTurn> thread : threads.values()) {
            List<AdaptiveTurn> ordered = thread.stream().sorted(Comparator.comparingInt(AdaptiveTurn::getPosition)).toList();
            if (!ordered.get(0).opens() || !ordered.get(0).answered()) continue;
            ThreadOutcome outcome = ThreadOutcome.of(ordered);
            String key = outcome.task().taskKey();
            String subject = key.contains("/") ? key.substring(0, key.lastIndexOf('/')) : key; // the halves of a topic share their points
            for (ThreadOutcome.CriterionOutcome c : outcome.criteria()) {
                String point = subject + "#" + c.criterion().id();
                if (c.status() == AnswerEvaluation.Status.MET) settled.add(point);
                else if (outcome.unresolved().contains(c) && !settled.contains(point)) open.putIfAbsent(point, Map.of("taskKey", key, "criterionId", c.criterion().id()));
            }
        }
        return open.values().stream().limit(UNRESOLVED).toList();
    }

    private record Material(List<Map<String, Object>> chunks, Map<String, String> contents) {
        static final Material NONE = new Material(List.of(), Map.of());
    }

    private Material material(String conceptId) {
        List<Map<String, Object>> chunks = new ArrayList<>();
        Map<String, String> contents = new HashMap<>();
        for (Map<String, Object> row : SourcePassages.find(neo4jClient, conceptId, CHUNKS)) {
            Map<String, Object> chunk = new HashMap<>();
            chunk.put("chunkId", String.valueOf(row.get("chunk_id")));
            chunk.put("content", row.get("content"));
            chunk.put("resourceId", row.get("resource_id"));
            chunk.put("resourceTitle", row.get("resource_title"));
            chunk.put("pageNumber", row.get("page_number"));
            chunks.add(chunk);
            contents.put(String.valueOf(row.get("chunk_id")), String.valueOf(row.get("content")));
        }
        return new Material(chunks, contents);
    }

    // --- views --------------------------------------------------------------------------------------------

    public PlacementViews.Interview get(String userId, UUID interviewId) {
        AdaptiveInterview interview = require(userId, interviewId);
        return view(interview, turns.findByInterviewIdOrderByPositionAsc(interviewId), null);
    }

    public List<PlacementViews.InterviewSummary> list(String userId, UUID opportunityId) {
        opportunities.require(userId, opportunityId);
        List<AdaptiveInterview> all = interviews.findByOpportunityIdOrderByStartedAtDesc(opportunityId);
        Map<UUID, List<AdaptiveTurn>> asked = turns.findByInterviewIdInOrderByAskedAtAsc(all.stream().map(AdaptiveInterview::getId).toList()).stream().collect(Collectors.groupingBy(AdaptiveTurn::getInterviewId));
        return all.stream().map(i -> {
            List<AdaptiveTurn> answered = asked.getOrDefault(i.getId(), List.of()).stream().filter(AdaptiveTurn::answered).toList();
            return new PlacementViews.InterviewSummary(i.getId(), i.getMode(), i.getMode().label(), i.getStatus(), i.getStartedAt(), i.getEndedAt(), answered.size(),
                    i.getStatus() == Status.ACTIVE ? null : PlacementMapper.pct(score(answered)));
        }).toList();
    }

    /** What the student gets to see at the end: every criterion with their own words, and what it changed. */
    public PlacementViews.Report report(String userId, UUID interviewId) {
        AdaptiveInterview interview = require(userId, interviewId);
        if (interview.getStatus() == Status.ACTIVE) throw new ConflictException("The evaluation is available when the interview has ended");
        PlacementOpportunity opportunity = opportunities.require(userId, interview.getOpportunityId());
        Profile profile = profiles.require(opportunity);
        List<AdaptiveTurn> answered = turns.findByInterviewIdOrderByPositionAsc(interviewId).stream().filter(AdaptiveTurn::answered).toList();
        Map<String, String> names = names(profile);
        Map<UUID, List<com.project.knowledgegraph.placement.domain.CompetencyEvidence>> rows = evidence.findByUserIdOrderByObservedAtAsc(userId).stream()
                .filter(e -> e.getInterviewId().equals(interviewId)).collect(Collectors.groupingBy(com.project.knowledgegraph.placement.domain.CompetencyEvidence::getThreadId));
        List<String> strengths = new ArrayList<>(), gaps = new ArrayList<>();
        List<PlacementViews.ThreadReport> threads = InterviewConductor.threads(answered).stream().map(thread -> {
            ThreadOutcome outcome = ThreadOutcome.of(thread);
            InterviewTask task = outcome.task();
            String name = names.getOrDefault(task.competencyId(), task.competencyId());
            for (ThreadOutcome.CriterionOutcome c : outcome.criteria()) {
                if (c.score() != null && c.score() >= 1) strengths.add(name + ": " + c.criterion().text());
                else if (c.criterion().core() && c.score() != null && c.status() != AnswerEvaluation.Status.MET) gaps.add(name + ": " + c.criterion().text());
            }
            return new PlacementViews.ThreadReport(thread.get(0).getThreadId(), task.title(), name, task.difficulty(), task.grounding(), task.citations(), PlacementMapper.pct(outcome.score()),
                    outcome.criteria().stream().map(c -> new PlacementViews.CriterionReport(c.criterion().text(), c.criterion().dimension(), c.criterion().core(), c.status(),
                            c.status() == AnswerEvaluation.Status.MET && c.score() < 1, c.sentence(), c.note())).toList(),
                    thread.stream().flatMap(t -> t.getEvaluation().contradictions().stream()).toList(), thread.stream().flatMap(t -> t.getEvaluation().differences().stream()).toList(),
                    rows.getOrDefault(thread.get(0).getThreadId(), List.of()).stream().map(e -> PlacementMapper.evidence(e, thread)).toList(),
                    thread.get(0).getClosingNote(), task.extension(), thread.stream().map(t -> PlacementMapper.turn(t, names)).toList());
        }).toList();
        Set<String> touched = answered.stream().map(t -> t.getTask().competencyId()).collect(Collectors.toSet());
        return new PlacementViews.Report(view(interview, answered, null), PlacementMapper.pct(score(answered)), strengths, gaps, threads,
                profile.entries().stream().filter(e -> touched.contains(e.competency().id())).map(PlacementMapper::competency).toList(), planService.next(opportunity.getId(), 3));
    }

    /** Average over the threads, or null */
    static Double score(List<AdaptiveTurn> answered) {
        List<Double> scores = InterviewConductor.threads(answered).stream().filter(t -> t.get(0).opens()).map(t -> ThreadOutcome.of(t).score()).filter(Objects::nonNull).toList();
        return scores.isEmpty() ? null : scores.stream().mapToDouble(Double::doubleValue).average().orElseThrow();
    }

    private static Map<String, String> names(Profile profile) {
        return profile.entries().stream().collect(Collectors.toMap(e -> e.competency().id(), e -> e.competency().name()));
    }

    private PlacementViews.Interview view(AdaptiveInterview interview, List<AdaptiveTurn> asked, String notice) {
        Map<String, String> names = profiles.names(interview.getOpportunityId());
        return PlacementMapper.interview(interview, asked, names, notice);
    }

    private AdaptiveInterview require(String userId, UUID interviewId) {
        AdaptiveInterview interview = interviews.findById(interviewId).orElseThrow(() -> new ResourceNotFoundException("Interview not found"));
        CurrentUser.requireOwner(interview.getUserId(), userId);
        return interview;
    }

    // --- helpers ------------------------------------------------------------------------------------------

    private static void store(Runnable write) {
        try {
            write.run();
        } catch (DataIntegrityViolationException e) {
            throw new ConflictException("This interview is being changed by another request; please reload it");
        } catch (DataAccessException | TransactionException e) {
            log.error("Could not store an interview: {}", e.getClass().getSimpleName());
            throw new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "The interview could not be saved. Please try again; an answer never counts twice.");
        }
    }

    private static String text(String value, int max, String name) {
        if (value == null) return "";
        if (value.length() > max) throw new IllegalArgumentException(name + " is longer than " + max + " characters");
        if (value.indexOf('\0') >= 0) throw new IllegalArgumentException(name + " contains invalid characters");
        return value;
    }

    private static int between(Integer value, int fallback, int min, int max, String name) {
        int result = value == null ? fallback : value;
        if (result < min || result > max) throw new IllegalArgumentException(name + " has to be between " + min + " and " + max);
        return result;
    }
}

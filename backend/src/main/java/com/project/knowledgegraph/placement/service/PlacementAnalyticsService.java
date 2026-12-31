package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.AdaptiveInterview;
import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import com.project.knowledgegraph.placement.domain.CompetencyEvidence;
import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.Level;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Status;
import com.project.knowledgegraph.placement.dto.PlacementViews;
import com.project.knowledgegraph.placement.dto.PlacementViews.Improvement;
import com.project.knowledgegraph.placement.dto.PlacementViews.LevelStats;
import com.project.knowledgegraph.placement.dto.PlacementViews.Mistake;
import com.project.knowledgegraph.placement.dto.PlacementViews.ModeStats;
import com.project.knowledgegraph.placement.dto.PlacementViews.Progress;
import com.project.knowledgegraph.placement.repository.AdaptiveInterviewRepository;
import com.project.knowledgegraph.placement.repository.AdaptiveTurnRepository;
import com.project.knowledgegraph.placement.repository.CompetencyEvidenceRepository;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Profile;
import com.project.knowledgegraph.placement.service.ThreadOutcome.CriterionOutcome;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Counts and compares what is stored. Where there are too few observations for a statement, there is none. */
@Service
public class PlacementAnalyticsService {

    /** Fewer observations are not split into an earlier and a later half. */
    static final int MIN_TO_COMPARE = 6;
    static final int MIN_FOR_PATTERN = 4;
    private static final int RECURRING = 2;

    private final OpportunityService opportunities;
    private final CompetencyProfiles profiles;
    private final AdaptiveInterviewRepository interviews;
    private final AdaptiveTurnRepository turns;
    private final CompetencyEvidenceRepository evidence;
    private final PreparationPlanService planService;

    public PlacementAnalyticsService(OpportunityService opportunities, CompetencyProfiles profiles, AdaptiveInterviewRepository interviews, AdaptiveTurnRepository turns,
                                     CompetencyEvidenceRepository evidence, PreparationPlanService planService) {
        this.opportunities = opportunities;
        this.profiles = profiles;
        this.interviews = interviews;
        this.turns = turns;
        this.evidence = evidence;
        this.planService = planService;
    }

    private record Thread(AdaptiveInterview interview, List<AdaptiveTurn> turns, ThreadOutcome outcome) {
        AdaptiveTurn opening() { return turns.get(0); }
        double score() { return outcome.score(); }
    }

    public PlacementViews.Analytics ofOpportunity(String userId, UUID opportunityId) {
        PlacementOpportunity opportunity = opportunities.require(userId, opportunityId);
        Profile profile = profiles.find(opportunity).orElse(null);
        List<PlacementViews.Competency> competencies = profile == null ? List.of() : profile.entries().stream().map(PlacementMapper::competency).toList();
        return analyse(interviews.findByOpportunityIdOrderByStartedAtDesc(opportunityId), userId, competencies, profiles.names(opportunityId), planService.next(opportunityId, 3));
    }

    /** Over all jobs of the student */
    public PlacementViews.Analytics overall(String userId) {
        Map<String, PlacementViews.Competency> competencies = new LinkedHashMap<>();
        List<PlacementViews.Activity> next = new ArrayList<>();
        for (PlacementViews.Opportunity o : opportunities.list(userId)) {
            if (!o.analysed() || o.status() != PlacementOpportunity.Status.ACTIVE) continue;
            opportunities.competencies(userId, o.id()).forEach(c -> competencies.putIfAbsent(c.id(), c));
            if (o.next() != null && next.size() < 3) next.add(o.next());
        }
        return analyse(interviews.findTop200ByUserIdOrderByStartedAtDesc(userId), userId, List.copyOf(competencies.values()),
                competencies.values().stream().collect(Collectors.toMap(PlacementViews.Competency::id, PlacementViews.Competency::name)), next);
    }

    private PlacementViews.Analytics analyse(List<AdaptiveInterview> all, String userId, List<PlacementViews.Competency> competencies, Map<String, String> names, List<PlacementViews.Activity> next) {
        Map<UUID, AdaptiveInterview> byId = all.stream().filter(i -> i.getStatus() == AdaptiveInterview.Status.COMPLETED).collect(Collectors.toMap(AdaptiveInterview::getId, i -> i));
        List<AdaptiveTurn> answered = turns.findByInterviewIdInOrderByAskedAtAsc(byId.keySet()).stream().filter(AdaptiveTurn::answered).toList();
        Map<UUID, List<AdaptiveTurn>> grouped = answered.stream().collect(Collectors.groupingBy(AdaptiveTurn::getThreadId, LinkedHashMap::new, Collectors.toList()));
        List<Thread> threads = grouped.values().stream().filter(t -> t.get(0).opens()).map(t -> new Thread(byId.get(t.get(0).getInterviewId()), t, ThreadOutcome.of(t)))
                .filter(t -> t.outcome().score() != null).toList();
        List<CompetencyEvidence> observations = evidence.findByUserIdOrderByObservedAtAsc(userId).stream().filter(e -> byId.containsKey(e.getInterviewId()) && e.isIndependent()).toList();

        List<Progress> progression = byId.values().stream().sorted(Comparator.comparing(AdaptiveInterview::getStartedAt)).map(i -> {
            List<Thread> own = threads.stream().filter(t -> t.interview().getId().equals(i.getId())).toList();
            return own.isEmpty() ? null : new Progress(i.getId(), i.getMode(), i.getStartedAt(), own.size(), average(own));
        }).filter(Objects::nonNull).toList();
        Map<InterviewMode, List<Thread>> byMode = group(threads, t -> t.interview().getMode(), InterviewMode.class);
        Map<Level, List<Thread>> byLevel = group(threads, t -> t.outcome().task().difficulty(), Level.class);

        return new PlacementViews.Analytics(byId.size(), answered.size(), (int) observations.stream().map(CompetencyEvidence::getThreadId).distinct().count(), progression,
                byMode.entrySet().stream().map(e -> new ModeStats(e.getKey(), e.getKey().label(), (int) e.getValue().stream().map(t -> t.interview().getId()).distinct().count(), e.getValue().size(), average(e.getValue()))).toList(),
                byLevel.entrySet().stream().map(e -> new LevelStats(e.getKey(), e.getValue().size(), average(e.getValue()))).toList(),
                competencies.stream().filter(c -> c.state().demonstrated()).toList(),
                competencies.stream().filter(c -> c.state() == CompetencyState.DEVELOPING).sorted(Comparator.comparing(c -> c.abilityPct() == null ? 0 : c.abilityPct())).toList(),
                recurring(threads, names), improvements(observations, names), patterns(threads), next, PlacementMapper.READINESS_NOTE);
    }

    private static <K extends Enum<K>> Map<K, List<Thread>> group(List<Thread> threads, Function<Thread, K> by, Class<K> type) {
        return threads.stream().collect(Collectors.groupingBy(by, () -> new EnumMap<>(type), Collectors.toList()));
    }

    private static int average(List<Thread> threads) {
        return (int) Math.round(threads.stream().mapToDouble(Thread::score).average().orElse(0) * 100);
    }

    /** The same essential point missing in several questions. The criteria of designs, stories and code have the same id in every task. */
    private static List<Mistake> recurring(List<Thread> threads, Map<String, String> names) {
        Map<String, List<Map.Entry<CriterionOutcome, Instant>>> missed = new LinkedHashMap<>();
        Map<String, String> competency = new HashMap<>();
        for (Thread t : threads) {
            String task = t.outcome().task().taskKey();
            String kind = task.startsWith("topic/") || task.startsWith("material/") ? task.substring(0, task.lastIndexOf('/')) : task.substring(0, task.indexOf('/'));
            for (CriterionOutcome c : t.outcome().criteria()) {
                if (!c.criterion().core() || c.status() == Status.MET || c.score() == null) continue;
                String key = kind + "#" + (task.startsWith("material/") ? c.criterion().text() : c.criterion().id());
                missed.computeIfAbsent(key, k -> new ArrayList<>()).add(Map.entry(c, t.opening().getAskedAt()));
                competency.put(key, names.getOrDefault(t.outcome().task().competencyId(), t.outcome().task().competencyId()));
            }
        }
        return missed.entrySet().stream().filter(e -> e.getValue().size() >= RECURRING)
                .map(e -> new Mistake(e.getValue().get(e.getValue().size() - 1).getKey().criterion().text(), competency.get(e.getKey()), e.getValue().size(),
                        e.getValue().stream().map(Map.Entry::getValue).max(Comparator.naturalOrder()).orElseThrow()))
                .sorted(Comparator.comparingInt(Mistake::times).reversed()).limit(10).toList();
    }

    private static List<Improvement> improvements(List<CompetencyEvidence> observations, Map<String, String> names) {
        return observations.stream().collect(Collectors.groupingBy(CompetencyEvidence::getCompetencyId, LinkedHashMap::new, Collectors.toList())).entrySet().stream()
                .filter(e -> e.getValue().size() >= MIN_TO_COMPARE && e.getValue().stream().map(CompetencyEvidence::getInterviewId).distinct().count() > 1).map(e -> {
                    List<CompetencyEvidence> rows = e.getValue();
                    int half = rows.size() / 2;
                    return new Improvement(e.getKey(), names.getOrDefault(e.getKey(), e.getKey()), mean(rows.subList(0, half)), mean(rows.subList(rows.size() - half, rows.size())), rows.size());
                }).toList();
    }

    private static int mean(List<CompetencyEvidence> rows) {
        return (int) Math.round(rows.stream().mapToDouble(CompetencyEvidence::getScore).average().orElse(0) * 100);
    }

    private static List<String> patterns(List<Thread> threads) {
        List<String> patterns = new ArrayList<>();
        if (threads.size() < MIN_FOR_PATTERN) return patterns;
        long helped = threads.stream().filter(t -> t.outcome().criteria().stream().anyMatch(c -> c.status() == Status.MET && c.score() < 1)).count();
        if (helped * 2 >= threads.size()) {
            patterns.add("In " + helped + " of " + threads.size() + " questions you knew more than your first answer said: an essential point only came after a follow-up. Try to answer more completely at once.");
        }
        long contradicted = threads.stream().filter(t -> t.turns().stream().anyMatch(x -> !x.getEvaluation().contradictions().isEmpty())).count();
        if (contradicted >= RECURRING) patterns.add("In " + contradicted + " of " + threads.size() + " questions a statement contradicted the reference. Say what you are unsure about instead of guessing.");
        long slow = threads.stream().filter(t -> Duration.between(t.opening().getAskedAt(), t.opening().getAnsweredAt()).toMinutes() > t.outcome().task().minutes()).count();
        if (slow * 2 >= threads.size()) patterns.add("In " + slow + " of " + threads.size() + " questions the first answer took longer than planned.");
        long declined = threads.stream().filter(t -> t.opening().getEvaluation().declined()).count();
        if (declined * 3 >= threads.size()) patterns.add("You passed on " + declined + " of " + threads.size() + " questions. Saying what you do know shows more than passing.");
        return patterns;
    }
}

package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.intelligence.service.StudyPlanScheduler;
import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.Importance;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.PreparationActivity.Type;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.DimensionEstimate;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Estimate;
import com.project.knowledgegraph.placement.service.RequirementPrioritizer.Priority;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Chooses what to do next to prepare for a job. Pure: each activity answers to one missing piece of evidence or
 * knowledge, and says which. The kind of activity follows from what is missing: reading does not show debugging.
 */
public final class PreparationPlanner {

    static final double KNOWN = 0.5;
    static final double FADED = 0.6;
    static final int DAYS_WITHOUT_DATE = 14;
    static final int MAX_DAYS = 42;
    static final int MAX_ACTIVITIES = 20;
    private static final int STEPS_PER_COMPETENCY = 4;
    /** This close to the interview, a full rehearsal is worth more than another detail. */
    private static final int REHEARSE_DAYS = 7;

    private PreparationPlanner() {}

    /** @param mastery null as long as the student was never assessed on it
     *  @param recall  the chance to remember it now, null like the mastery */
    public record ConceptInfo(String id, String name, Double mastery, Double recall, boolean hasMaterial, int openMisconceptions, List<String> prerequisites) {}

    public record Target(Priority priority, Estimate estimate, List<ConceptInfo> concepts, List<String> missingConcepts) {}

    /** @param allConcepts also the prerequisites of the targets' concepts, by id */
    public record Situation(List<Target> targets, Map<String, ConceptInfo> allConcepts, LocalDate today, LocalDate interviewDate, int dailyMinutes,
                            Collection<InterviewMode> preferredModes, boolean hasProject, Set<String> justCompleted) {}

    public record Proposal(
            String key, Type type, String title, String competencyId, String competencyName, Dimension dimension, InterviewMode mode, String conceptId,
            String conceptName, Importance importance, String reason, String evidence, String prerequisite, String demonstrates, int minutes) {}

    /** @param day null if it does not fit before the interview */
    public record Scheduled(Proposal proposal, LocalDate day) {}

    /** @param leftOut how many activities did not fit into the time until the interview */
    public record Plan(List<Scheduled> activities, int leftOut) {}

    public static Plan plan(Situation s) {
        Map<Importance, List<List<Proposal>>> byTier = new EnumMap<>(Importance.class);
        for (Target t : s.targets()) {
            if (t.priority().importance() == Importance.OPTIONAL) continue;
            List<Proposal> steps = steps(t, s).stream().filter(p -> !s.justCompleted().contains(p.key())).limit(STEPS_PER_COMPETENCY).toList();
            if (!steps.isEmpty()) byTier.computeIfAbsent(t.priority().importance(), k -> new ArrayList<>()).add(steps);
        }
        // The first step of every competency of a tier comes before the second one of any, so that nothing essential waits for long
        Map<String, Proposal> chosen = new LinkedHashMap<>();
        for (List<List<Proposal>> tier : byTier.values()) {
            for (int round = 0; round < STEPS_PER_COMPETENCY; round++) {
                for (List<Proposal> steps : tier) {
                    if (round < steps.size()) chosen.putIfAbsent(steps.get(round).key(), steps.get(round));
                }
            }
        }
        List<Proposal> wanted = new ArrayList<>(chosen.values());
        Proposal rehearsal = rehearsal(s);
        boolean soon = s.interviewDate() != null && ChronoUnit.DAYS.between(s.today(), s.interviewDate()) <= REHEARSE_DAYS;
        if (rehearsal != null && !s.justCompleted().contains(rehearsal.key())) wanted.add(soon ? Math.min(3, wanted.size()) : wanted.size(), rehearsal);
        return schedule(wanted, s);
    }

    private static Plan schedule(List<Proposal> wanted, Situation s) {
        int days = s.interviewDate() == null ? DAYS_WITHOUT_DATE : (int) Math.max(1, Math.min(MAX_DAYS, ChronoUnit.DAYS.between(s.today(), s.interviewDate())));
        List<Proposal> fitting = new ArrayList<>();
        int minutes = 0;
        for (Proposal p : wanted) {
            if (fitting.size() < MAX_ACTIVITIES && (minutes + p.minutes() <= days * s.dailyMinutes() || fitting.isEmpty())) {
                fitting.add(p);
                minutes += p.minutes();
            }
        }
        Map<Integer, Integer> firstDay = StudyPlanScheduler.schedule(fitting.stream().map(Proposal::minutes).toList(), days, s.dailyMinutes()).stream()
                .collect(Collectors.toMap(StudyPlanScheduler.StudyBlock::conceptIndex, StudyPlanScheduler.StudyBlock::day, (a, b) -> a));
        List<Scheduled> result = new ArrayList<>();
        for (int i = 0; i < fitting.size(); i++) {
            int day = firstDay.getOrDefault(i, StudyPlanScheduler.UNSCHEDULED_DAY);
            result.add(new Scheduled(fitting.get(i), day == StudyPlanScheduler.UNSCHEDULED_DAY ? null : s.today().plusDays(day - 1L)));
        }
        return new Plan(result, wanted.size() - fitting.size());
    }

    // --- what one competency needs ------------------------------------------------------------------------

    private static List<Proposal> steps(Target t, Situation s) {
        if (t.estimate().state() == CompetencyState.CONSISTENTLY_DEMONSTRATED) return List.of();
        List<Proposal> knowledge = new ArrayList<>();
        t.concepts().stream().filter(c -> c.openMisconceptions() > 0).findFirst().ifPresent(c -> knowledge.add(concept(t, Type.REVISIT_MISCONCEPTION, c, 15,
                "Correct your misconception about " + c.name(), "Something you said about " + c.name() + " contradicts your material.",
                c.openMisconceptions() + " open misconception" + (c.openMisconceptions() == 1 ? "" : "s"), null, "That you no longer hold the wrong idea"))); 

        ConceptInfo weak = t.concepts().stream().filter(c -> c.mastery() == null || c.mastery() < KNOWN).filter(ConceptInfo::hasMaterial).findFirst().orElse(null);
        if (weak != null && !t.estimate().state().demonstrated()) {
            ConceptInfo base = weak.prerequisites().stream().map(s.allConcepts()::get).filter(Objects::nonNull)
                    .filter(p -> p.hasMaterial() && p.mastery() != null && p.mastery() < KNOWN).findFirst().orElse(null);
            if (base != null) {
                knowledge.add(concept(t, Type.STUDY_CONCEPT, base, 25, "Study " + base.name(), weak.name() + " builds on it, and you do not know it well yet.", mastery(base), null,
                        "That you have the basis for " + weak.name()));
            }
            knowledge.add(concept(t, Type.STUDY_CONCEPT, weak, 25, "Study " + weak.name(),
                    weak.mastery() == null ? "It belongs to " + name(t) + ", and nothing is known about your knowledge of it." : "It belongs to " + name(t) + ", and your last results on it were weak.",
                    mastery(weak), base == null ? null : base.name(), "That you know what " + weak.name() + " is and how it works"));
        }
        t.concepts().stream().filter(c -> c.mastery() != null && c.mastery() >= KNOWN && c.recall() != null && c.recall() < FADED).findFirst()
                .ifPresent(c -> knowledge.add(concept(t, Type.REVISE_CONCEPT, c, 15, "Revise " + c.name(), "You knew it once, but it is fading.",
                        "Estimated recall " + pct(c.recall()), null, "That you still remember " + c.name())));
        if (open(t, Dimension.TECHNICAL_EXPLANATION)) {
            t.concepts().stream().filter(c -> c.hasMaterial() && c.mastery() != null && c.mastery() >= KNOWN).findFirst()
                    .ifPresent(c -> knowledge.add(concept(t, Type.FEYNMAN_EXPLANATION, c, 15, "Explain " + c.name() + " in your own words",
                            "You know it, but have not shown yet that you can explain it.", mastery(c) + "; " + state(t, Dimension.TECHNICAL_EXPLANATION), null,
                            "That you can explain " + c.name() + " without help")));
        }
        List<Proposal> later = new ArrayList<>(); // practice is possible without it, so it does not hold anything up
        if (t.concepts().stream().noneMatch(ConceptInfo::hasMaterial) && t.priority().importance().required()
                && t.priority().competency().modes().contains(InterviewMode.FUNDAMENTALS)) {
            boolean explicit = t.priority().competency().classification() == com.project.knowledgegraph.placement.dto.JobAnalysis.Classification.EXPLICIT_MANDATORY;
            String needText = explicit
                    ? "The role lists it as a requirement, but none of your material covers it. Until then, questions come from reference notes."
                    : "The described work needs it, though none of your material covers it yet. Until then, questions come from reference notes.";
            later.add(new Proposal(key(Type.ADD_MATERIAL, t, null, null, null), Type.ADD_MATERIAL, "Add material about " + name(t), id(t), name(t), null, null, null, null,
                    t.priority().importance(), needText,
                    t.missingConcepts().isEmpty() ? "No passages found" : "Not in your knowledge graph: " + String.join(", ", t.missingConcepts().stream().limit(4).toList()),
                    null, "Nothing by itself; it makes studying and grounded questions possible", 10));
        }

        List<Proposal> practice = practice(t, s);
        // A gap in knowledge first, then the ability that depends on it, and so on
        List<Proposal> steps = new ArrayList<>();
        for (int i = 0; i < Math.max(knowledge.size(), practice.size()); i++) {
            if (i < knowledge.size()) steps.add(knowledge.get(i));
            if (i < practice.size()) steps.add(practice.get(i));
        }
        steps.addAll(later);
        return steps;
    }

    /** One interview activity for each kind of round that can still show something new */
    private static List<Proposal> practice(Target t, Situation s) {
        Map<InterviewMode, DimensionEstimate> byMode = new LinkedHashMap<>();
        t.estimate().dimensions().stream().filter(d -> d.dimension() != Dimension.TIME_CONSTRAINED_PERFORMANCE && d.state() != CompetencyState.CONSISTENTLY_DEMONSTRATED)
                .filter(d -> !t.estimate().state().demonstrated() || !d.state().demonstrated())
                .sorted(Comparator.comparing((DimensionEstimate d) -> d.state().demonstrated()).thenComparingDouble(DimensionEstimate::confidence))
                .forEach(d -> {
                    InterviewMode mode = modeFor(d.dimension(), t.priority().competency().modes());
                    if (mode != null) byMode.putIfAbsent(mode, d);
                });
        return byMode.entrySet().stream().sorted(Comparator.comparing(e -> !s.preferredModes().contains(e.getKey()))).map(e -> practice(t, e.getKey(), e.getValue(), s)).toList();
    }

    /** The round that shows an ability, among those that the competency can be asked about in */
    static InterviewMode modeFor(Dimension dimension, List<InterviewMode> modes) {
        List<InterviewMode> suitable = switch (dimension) {
            case PROBLEM_SOLVING -> List.of(InterviewMode.DSA, InterviewMode.SYSTEM_DESIGN, InterviewMode.PROJECT, InterviewMode.BEHAVIOURAL);
            case COMPLEXITY_ANALYSIS -> List.of(InterviewMode.DSA, InterviewMode.FUNDAMENTALS);
            case DEBUGGING -> List.of(InterviewMode.DEBUGGING, InterviewMode.FUNDAMENTALS);
            case TRADE_OFF_REASONING -> List.of(InterviewMode.SYSTEM_DESIGN, InterviewMode.PROJECT, InterviewMode.FUNDAMENTALS);
            case COMMUNICATION -> List.of(InterviewMode.BEHAVIOURAL, InterviewMode.PROJECT);
            case CONCEPTUAL_UNDERSTANDING, TECHNICAL_EXPLANATION, PRACTICAL_APPLICATION ->
                    List.of(InterviewMode.FUNDAMENTALS, InterviewMode.PROJECT, InterviewMode.SYSTEM_DESIGN, InterviewMode.DEBUGGING);
            case TIME_CONSTRAINED_PERFORMANCE -> List.of();
        };
        return suitable.stream().filter(modes::contains).findFirst().orElse(modes.isEmpty() ? null : modes.get(0));
    }

    private static Proposal practice(Target t, InterviewMode mode, DimensionEstimate d, Situation s) {
        Type type = switch (mode) {
            case DSA -> Type.CODING_PROBLEM;
            case DEBUGGING -> Type.DEBUGGING;
            case SYSTEM_DESIGN -> Type.SYSTEM_DESIGN;
            case FUNDAMENTALS, PROJECT, BEHAVIOURAL -> Type.INTERVIEW_QUESTION;
        };
        String title = switch (mode) {
            case DSA -> "Solve a coding problem and explain its complexity";
            case DEBUGGING -> "Find the cause of a fault (" + name(t) + ")";
            case SYSTEM_DESIGN -> "Work through a system design";
            case FUNDAMENTALS -> "Answer interview questions about " + name(t);
            case PROJECT -> s.hasProject() ? "Defend the decisions in one of your projects" : "Describe one of your projects, then defend its decisions";
            case BEHAVIOURAL -> "Tell the story behind a behavioural question";
        };
        String ability = d.dimension().label().toLowerCase(Locale.ROOT);
        String reason = switch (d.state()) {
            case INSUFFICIENT_EVIDENCE -> d.observations() == 0 ? "Nothing shows your " + ability + " in " + name(t) + " yet." : "There is too little evidence of your " + ability + " in " + name(t) + ".";
            case DEVELOPING -> "Your " + ability + " in " + name(t) + " was not reliable so far.";
            default -> "Your " + ability + " in " + name(t) + " was shown, but not on different days yet.";
        };
        int minutes = switch (mode) { case DSA -> 35; case SYSTEM_DESIGN -> 40; case DEBUGGING -> 25; default -> 20; };
        return new Proposal(key(type, t, null, null, mode), type, title, id(t), name(t), d.dimension(), mode, null, null, t.priority().importance(),
                reason, state(t, d.dimension()), null, "Your " + ability + " in " + name(t) + " at " + d.required().name().toLowerCase(Locale.ROOT) + " level", minutes);
    }

    /** A complete interview, once there is something to rehearse */
    private static Proposal rehearsal(Situation s) {
        List<Target> required = s.targets().stream().filter(t -> t.priority().importance().required()).toList();
        long assessed = required.stream().filter(t -> t.estimate().observations() > 0).count();
        if (required.isEmpty() || assessed * 2 < required.size()) return null;
        InterviewMode mode = s.preferredModes().stream().filter(m -> required.stream().anyMatch(t -> t.priority().competency().modes().contains(m))).findFirst().orElse(InterviewMode.FUNDAMENTALS);
        return new Proposal("MOCK_INTERVIEW|" + mode, Type.MOCK_INTERVIEW, "Rehearse a complete interview: " + mode.label(), null, null, Dimension.TIME_CONSTRAINED_PERFORMANCE, mode,
                null, null, Importance.IMPORTANT, "Most requirements were practised one at a time. A full interview mixes them under time pressure.",
                assessed + " of " + required.size() + " requirements have been asked about", null, "That you can switch between subjects within the time of a real interview", mode.minutes());
    }

    // --- helpers ------------------------------------------------------------------------------------------

    private static Proposal concept(Target t, Type type, ConceptInfo c, int minutes, String title, String reason, String evidence, String prerequisite, String demonstrates) {
        return new Proposal(key(type, null, null, c, null), type, title, id(t), name(t), type == Type.FEYNMAN_EXPLANATION ? Dimension.TECHNICAL_EXPLANATION : Dimension.CONCEPTUAL_UNDERSTANDING,
                null, c.id(), c.name(), t.priority().importance(), reason, evidence, prerequisite, demonstrates, minutes);
    }

    private static String key(Type type, Target t, Dimension dimension, ConceptInfo concept, InterviewMode mode) {
        return type + "|" + (t == null ? "" : id(t)) + "|" + (dimension == null ? "" : dimension) + "|" + (concept == null ? "" : concept.id()) + "|" + (mode == null ? "" : mode);
    }

    private static String id(Target t) { return t.priority().competency().id(); }

    private static String name(Target t) { return t.priority().competency().name(); }

    private static boolean open(Target t, Dimension d) {
        DimensionEstimate e = t.estimate().dimension(d);
        return e != null && !e.state().demonstrated();
    }

    private static String mastery(ConceptInfo c) {
        return c.mastery() == null ? "Never assessed" : "Estimated mastery " + pct(c.mastery());
    }

    private static String state(Target t, Dimension d) {
        DimensionEstimate e = t.estimate().dimension(d);
        int n = e == null ? 0 : e.observations();
        return n == 0 ? "No observation of " + d.label().toLowerCase(Locale.ROOT) : n + " observation" + (n == 1 ? "" : "s") + " of " + d.label().toLowerCase(Locale.ROOT)
                + (e.ability() == null ? "" : ", " + e.state().name().toLowerCase(Locale.ROOT).replace('_', ' '));
    }

    private static String pct(double share) {
        return Math.round(share * 100) + "%";
    }
}

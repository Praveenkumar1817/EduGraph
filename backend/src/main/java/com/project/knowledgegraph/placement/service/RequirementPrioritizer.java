package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.Importance;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Competency;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Decides how much each competency matters for a job, by rules that can be read out as reasons. There are no weights:
 * a tier says what comes first, and the reasons say why.
 */
public final class RequirementPrioritizer {

    /** From this many separate statements on, a job insists on something. */
    static final int REPEATED = 3;
    /** This many required competencies that build on another make that one essential. */
    static final int FOUNDATION_OF = 2;
    static final double UNSURE = 0.5;
    /** A role depends on what this share of its postings asks for. */
    static final double NEARLY_ALL = 0.70;

    private RequirementPrioritizer() {}

    /** @param reasons why it has this importance, the main one first */
    public record Priority(Competency competency, Importance importance, List<String> reasons) {}

    /** The most important first */
    public static List<Priority> prioritize(JobAnalysis analysis) {
        return analysis.competencies().stream()
                .map(c -> c.postings() != null && analysis.research() != null ? shared(c, analysis.research().postings()) : priority(c, analysis.competencies(), analysis.research() != null))
                .sorted(Comparator.comparing(Priority::importance)
                        .thenComparing(p -> p.competency().classification())
                        .thenComparing(p -> -p.competency().mentions())
                        .thenComparing(p -> -p.competency().confidence())
                        .thenComparing(p -> p.competency().name()))
                .toList();
    }

    /** For a role, what counts is how many of its postings ask for something. */
    private static Priority shared(Competency c, int total) {
        List<String> reasons = new ArrayList<>(List.of(c.postings() + " of " + total + " current postings ask for it"
                + (c.requiredIn() == null || c.requiredIn() == 0 ? "" : ", " + c.requiredIn() + " as a requirement")));
        Importance importance = switch (c.classification()) {
            case EXPLICIT_MANDATORY -> c.postings() >= NEARLY_ALL * total ? Importance.CRITICAL : Importance.IMPORTANT;
            case EXPLICIT_PREFERRED, STRONGLY_IMPLIED -> Importance.SUPPORTING;
            case WEAKLY_INFERRED -> Importance.OPTIONAL;
        };
        if (c.inTitle()) {
            importance = importance.higher();
            reasons.add("It is part of the name of the role");
        }
        return new Priority(c, importance, reasons);
    }

    private static Priority priority(Competency c, List<Competency> all, boolean role) {
        List<String> reasons = new ArrayList<>();
        if (c.standing()) {
            reasons.add(role ? "Few postings mention it, but most interviews ask about it" : "The description does not mention it, but most interviews ask about it");
            return new Priority(c, Importance.SUPPORTING, reasons);
        }
        Importance importance = switch (c.classification()) {
            case EXPLICIT_MANDATORY -> {
                reasons.add("The job states it as a requirement");
                yield Importance.IMPORTANT;
            }
            case EXPLICIT_PREFERRED -> {
                reasons.add("The job names it as an advantage, not as a requirement");
                yield Importance.SUPPORTING;
            }
            case STRONGLY_IMPLIED -> {
                reasons.add("The described work needs it, although it is not listed as a requirement");
                yield Importance.SUPPORTING;
            }
            case WEAKLY_INFERRED -> {
                reasons.add("It is only hinted at");
                yield Importance.OPTIONAL;
            }
        };

        List<String> promotions = new ArrayList<>();
        if (c.inTitle()) promotions.add("It is part of the job title");
        if (c.mentions() >= REPEATED) promotions.add("It is mentioned in " + c.mentions() + " places");
        List<String> dependents = all.stream()
                .filter(o -> o.classification() == Classification.EXPLICIT_MANDATORY && o.buildsOn().contains(c.id())).map(Competency::name).toList();
        if (dependents.size() >= FOUNDATION_OF) promotions.add("Other requirements build on it: " + String.join(", ", dependents));
        // An advantage stays one however often it is mentioned
        if (!promotions.isEmpty() && c.classification() != Classification.EXPLICIT_PREFERRED) {
            importance = importance.higher();
            reasons.addAll(promotions);
        }
        if (c.confidence() < UNSURE && c.classification() != Classification.WEAKLY_INFERRED) {
            importance = importance.lower();
            reasons.add("It is not certain that the description means this");
        }
        return new Priority(c, importance, reasons);
    }
}

package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import com.project.knowledgegraph.placement.domain.CompetencyState;
import com.project.knowledgegraph.placement.domain.Dimension;
import com.project.knowledgegraph.placement.domain.FollowUpAction;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.Level;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Status;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.DimensionEstimate;
import com.project.knowledgegraph.placement.service.CompetencyEstimator.Estimate;
import com.project.knowledgegraph.placement.service.ThreadOutcome.CriterionOutcome;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Decides what an interviewer does next. Pure rules on the stored interview: the same answers always lead to the same
 * decision, and no language model takes part in it.
 */
public final class InterviewConductor {

    static final int MAX_FOLLOW_UPS = 3;
    /** After this many answers in a row that added nothing, asking on would only be uncomfortable. */
    static final int STUCK = 2;
    private static final int THREADS_PER_COMPETENCY = 3;
    private static final int THREADS_IF_ONLY_ONE = 6;

    private InterviewConductor() {}

    /** One competency of the interview with what was known about it when the interview started */
    public record Subject(String competencyId, String name, List<Dimension> dimensions, Estimate estimate) {}

    /** @param subjects the most important first */
    public record Situation(InterviewMode mode, Level target, List<Subject> subjects, List<AdaptiveTurn> turns, int maxTurns, Instant deadline, Instant now) {}

    /** @param dimension the ability to look at, or null if any will do */
    public record Opening(String competencyId, Level level, Dimension dimension, String reason) {}

    public sealed interface Decision permits FollowUp, NewQuestion, Finish {}

    /** @param sentence the student's statement that it refers to, or null */
    public record FollowUp(FollowUpAction action, String criterionId, String sentence, String reason) implements Decision {}

    /** @param openings in the order to try them, because there may be no further task for one */
    public record NewQuestion(List<Opening> openings) implements Decision {}

    public record Finish(String reason) implements Decision {}

    public static Decision decide(Situation s) {
        List<AdaptiveTurn> last = s.turns().isEmpty() ? List.of() : thread(s.turns(), s.turns().get(s.turns().size() - 1).getThreadId());
        if (!last.isEmpty() && !last.get(last.size() - 1).answered()) throw new IllegalStateException("The last question was not answered yet");
        if (!s.now().isBefore(s.deadline())) return new Finish("The time is up.");
        if (s.turns().size() >= s.maxTurns()) return new Finish("All planned questions were asked.");
        if (!last.isEmpty()) {
            Optional<FollowUp> followUp = followUp(last);
            if (followUp.isPresent()) return followUp.get();
        }
        List<Opening> openings = openings(s);
        return openings.isEmpty() ? new Finish("There is enough evidence about everything that this interview is about.") : new NewQuestion(openings);
    }

    static List<AdaptiveTurn> thread(Collection<AdaptiveTurn> turns, UUID threadId) {
        return turns.stream().filter(t -> t.getThreadId().equals(threadId)).sorted(Comparator.comparingInt(AdaptiveTurn::getPosition)).toList();
    }

    /** The threads of an interview in their order */
    static List<List<AdaptiveTurn>> threads(Collection<AdaptiveTurn> turns) {
        Map<UUID, List<AdaptiveTurn>> threads = new LinkedHashMap<>();
        turns.stream().sorted(Comparator.comparingInt(AdaptiveTurn::getPosition)).forEach(t -> threads.computeIfAbsent(t.getThreadId(), k -> new ArrayList<>()).add(t));
        return List.copyOf(threads.values());
    }

    // --- within a thread ------------------------------------------------------------------------------

    static Optional<FollowUp> followUp(List<AdaptiveTurn> thread) {
        ThreadOutcome outcome = ThreadOutcome.of(thread);
        if (thread.size() - 1 >= MAX_FOLLOW_UPS || outcome.withoutProgress() >= STUCK) return Optional.empty();

        AnswerEvaluation latest = thread.get(thread.size() - 1).getEvaluation();
        if (thread.stream().noneMatch(ThreadOutcome::isCounterexample)) {
            String wrong = latest.contradictions().stream().map(AnswerEvaluation.Contradiction::sentence).findFirst()
                    .or(() -> outcome.criteria().stream().filter(c -> c.status() == Status.CONTRADICTED).map(CriterionOutcome::sentence).filter(Objects::nonNull).findFirst())
                    .orElse(null);
            if (wrong != null) {
                String criterion = outcome.criteria().stream().filter(c -> c.status() == Status.CONTRADICTED).map(c -> c.criterion().id()).findFirst().orElse(null);
                return Optional.of(new FollowUp(FollowUpAction.COUNTEREXAMPLE, criterion, wrong, "One of your statements does not agree with the reference."));
            }
        }
        List<CriterionOutcome> open = outcome.criteria().stream().filter(c -> !c.probed() && c.criterion().core()).toList();
        Optional<CriterionOutcome> partial = open.stream().filter(c -> c.status() == Status.PARTIAL).findFirst();
        if (partial.isPresent()) {
            CriterionOutcome c = partial.get();
            return Optional.of(new FollowUp(FollowUpAction.CLARIFY, c.criterion().id(), c.sentence(), "You touched on something important that was not clear yet."));
        }
        Optional<CriterionOutcome> missing = open.stream().filter(c -> c.status() == Status.NOT_SHOWN).findFirst();
        if (missing.isPresent()) {
            return Optional.of(new FollowUp(FollowUpAction.PROBE, missing.get().criterion().id(), null, "An essential part of the answer was still missing."));
        }
        // A complete first answer is worth one look beneath the surface
        if (thread.size() == 1 && outcome.complete()) {
            return outcome.criteria().stream().filter(c -> !c.criterion().core() && c.status() == Status.NOT_SHOWN).findFirst()
                    .map(c -> new FollowUp(FollowUpAction.PROBE, c.criterion().id(), null, "Your answer was complete, so this goes deeper."));
        }
        return Optional.empty();
    }

    // --- the next task ----------------------------------------------------------------------------------

    private static List<Opening> openings(Situation s) {
        List<List<AdaptiveTurn>> threads = threads(s.turns());
        Map<String, List<ThreadOutcome>> done = new LinkedHashMap<>();
        threads.forEach(t -> done.computeIfAbsent(t.get(0).getTask().competencyId(), k -> new ArrayList<>()).add(ThreadOutcome.of(t)));
        int limit = s.subjects().size() == 1 ? THREADS_IF_ONLY_ONE : THREADS_PER_COMPETENCY;
        String current = threads.isEmpty() ? null : threads.get(threads.size() - 1).get(0).getTask().competencyId();

        List<Subject> order = new ArrayList<>(s.subjects().stream().filter(c -> done.getOrDefault(c.competencyId(), List.of()).size() < limit)
                .sorted(Comparator.comparingInt((Subject c) -> done.getOrDefault(c.competencyId(), List.of()).size())).toList());
        // After a strong answer the same subject goes on one level higher, once, before the next one
        List<ThreadOutcome> recent = current == null ? List.of() : done.get(current);
        if (recent.size() == 1 && strong(recent.get(0))) {
            order.stream().filter(c -> c.competencyId().equals(current)).findFirst().ifPresent(c -> {
                order.remove(c);
                order.add(0, c);
            });
        }
        return order.stream().map(c -> opening(c, done.getOrDefault(c.competencyId(), List.of()), s)).toList();
    }

    private static boolean strong(ThreadOutcome t) {
        return t.score() != null && t.score() >= EvidencePolicy.STRONG;
    }

    private static Opening opening(Subject c, List<ThreadOutcome> done, Situation s) {
        Dimension dimension = s.mode() == InterviewMode.FUNDAMENTALS ? leastKnown(c, done) : null;
        if (done.isEmpty()) {
            Estimate e = c.estimate();
            if (e.state().demonstrated()) {
                return new Opening(c.competencyId(), s.target(), dimension, c.name() + " was shown before; this checks it at the level of the job.");
            }
            if (e.state() == CompetencyState.DEVELOPING && e.ability() != null && e.ability() < EvidencePolicy.LOW) {
                return new Opening(c.competencyId(), Level.FOUNDATIONAL, dimension, c.name() + " was difficult before, so this starts with the basics.");
            }
            Level start = s.target().atLeast(Level.ADVANCED) ? s.target().easier() : s.target();
            return new Opening(c.competencyId(), start, dimension, e.observations() == 0
                    ? "Nothing is known yet about your " + c.name() + " in interviews." : "There is not enough evidence about " + c.name() + " yet.");
        }
        ThreadOutcome before = done.get(done.size() - 1);
        Level level = before.task().difficulty();
        Double score = before.score();
        if (score != null && score >= EvidencePolicy.STRONG) {
            return new Opening(c.competencyId(), level.harder(), dimension, "Your last answer about " + c.name() + " was strong, so this is harder.");
        }
        if (score != null && score < EvidencePolicy.LOW) {
            return new Opening(c.competencyId(), level.easier(), dimension, "The last question about " + c.name() + " was difficult, so this one is easier.");
        }
        return new Opening(c.competencyId(), level, dimension, "One more question makes the picture of your " + c.name() + " clearer.");
    }

    /** The ability with the least evidence, counting what this interview has asked already */
    private static Dimension leastKnown(Subject c, List<ThreadOutcome> done) {
        return c.dimensions().stream().filter(d -> d != Dimension.TIME_CONSTRAINED_PERFORMANCE).min(Comparator.comparingDouble(d -> {
            DimensionEstimate e = c.estimate().dimension(d);
            long asked = done.stream().filter(t -> t.dimensions().stream().anyMatch(x -> x.dimension() == d)).count();
            return (e == null ? 0 : e.confidence()) + asked;
        })).orElse(null);
    }
}

package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.placement.domain.FollowUpAction;
import com.project.knowledgegraph.placement.domain.PlacementProject;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation;
import com.project.knowledgegraph.placement.dto.InterviewTask;
import com.project.knowledgegraph.placement.dto.InterviewTask.FollowUp;
import com.project.knowledgegraph.placement.dto.InterviewTask.Grounding;
import com.project.knowledgegraph.placement.dto.InterviewTask.Offer;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * The placement endpoints of the AI service. Nothing that comes back is trusted: an answer that names unknown concepts
 * or quotes something that was never said is refused as a whole, and nothing of it is stored.
 */
@Component
public class PlacementAi {

    private static final Logger log = LoggerFactory.getLogger(PlacementAi.class);

    private final AiServiceClient client;

    public PlacementAi(AiServiceClient client) {
        this.client = client;
    }

    public JobAnalysis analyse(String title, String description, List<Map<String, Object>> concepts) {
        JobAnalysis analysis = client.placement("/analyse-jd", Map.of("title", title, "description", description, "concepts", concepts), JobAnalysis.class, "job description reader");
        String text = plain(title + " " + description);
        boolean sound = consistent(analysis, concepts)
                && analysis.requirements().stream().allMatch(r -> r.classification() != null && r.text() != null && text.contains(plain(r.text())));
        return require(sound, analysis, "job description reader");
    }

    private static boolean consistent(JobAnalysis analysis, List<Map<String, Object>> concepts) {
        Set<Object> known = concepts.stream().map(c -> c.get("id")).collect(Collectors.toSet());
        return analysis != null && analysis.requirements() != null && analysis.competencies() != null && !analysis.competencies().isEmpty() && analysis.targetLevel() != null
                && analysis.competencies().stream().map(JobAnalysis.Competency::id).distinct().count() == analysis.competencies().size()
                && analysis.competencies().stream().allMatch(c -> c.id() != null && c.name() != null && c.classification() != null && c.dimensions() != null && !c.dimensions().isEmpty()
                        && c.modes() != null && !c.modes().isEmpty() && c.buildsOn() != null && c.concepts() != null && c.missingConcepts() != null
                        && c.concepts().stream().allMatch(k -> known.contains(k.conceptId())));
    }

    /** What current postings for a role have in common. Every requirement names the posting that it is quoted from. */
    public JobAnalysis analyseRole(String role, List<Map<String, Object>> concepts) {
        JobAnalysis analysis = client.placement("/analyse-role", Map.of("role", role, "concepts", concepts), JobAnalysis.class, "research of roles");
        boolean sound = consistent(analysis, concepts) && analysis.research() != null && analysis.research().postings() > 0 && analysis.research().examples() != null
                && analysis.requirements().stream().allMatch(r -> r.classification() != null && r.text() != null && r.sourceName() != null && web(r.sourceUrl()))
                && analysis.research().examples().stream().allMatch(p -> web(p.url()))
                && analysis.competencies().stream().allMatch(c -> c.standing() || c.postings() != null && c.postings() <= analysis.research().postings());
        return require(sound, analysis, "research of roles");
    }

    /** A text to read up on something. @param concept what it is about, in the words of the request */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record StudyPage(String concept, String title, String url, String description, String source, String licence, String text) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record StudyPages(List<StudyPage> pages) {}

    /** @param exclude addresses of pages that are known already */
    public List<StudyPage> studyPages(String name, List<String> concepts, Collection<String> exclude, int limit) {
        StudyPages found = client.placement("/study-pages", Map.of("name", name, "concepts", concepts.stream().limit(40).toList(), "excludeUrls", exclude.stream().limit(200).toList(), "limit", limit),
                StudyPages.class, "search for study material");
        boolean sound = found != null && found.pages() != null && found.pages().stream().allMatch(p -> p.title() != null && web(p.url()) && p.source() != null && p.licence() != null
                && p.text() != null && !p.text().isBlank() && p.concept() != null && (p.concept().equals(name) || concepts.contains(p.concept()) || name.contains(p.concept())));
        return require(sound, found, "search for study material").pages();
    }

    private static boolean web(String address) {
        return address != null && address.startsWith("https://");
    }

    /** @param chunks what was sent as material, by chunk id */
    public Offer nextTask(Map<String, Object> request, Map<String, String> chunks) {
        Offer offer = client.placement("/tasks/next", request, Offer.class, "question generator");
        InterviewTask t = offer == null ? null : offer.task();
        boolean sound = offer != null && (t == null ? offer.limitation() != null
                : t.taskKey() != null && t.prompt() != null && !t.prompt().isBlank() && t.kind() != null && t.difficulty() != null && t.grounding() != null
                && Objects.equals(t.competencyId(), request.get("competencyId")) && Objects.equals(String.valueOf(t.mode()), String.valueOf(request.get("mode")))
                && t.criteria() != null && !t.criteria().isEmpty() && t.criteria().stream().allMatch(c -> c.id() != null && c.dimension() != null && c.text() != null && c.probe() != null)
                && t.citations() != null && (t.grounding() != Grounding.MATERIAL || (!t.citations().isEmpty() && t.citations().stream().allMatch(e -> quoted(e, chunks)))));
        return require(sound, offer, "question generator");
    }

    public FollowUp followUp(InterviewTask task, FollowUpAction action, String criterionId, String sentence, String answer, List<String> asked) {
        Map<String, Object> request = new HashMap<>(Map.of("task", task, "action", action, "answer", answer, "askedPrompts", asked));
        if (criterionId != null) request.put("criterionId", criterionId);
        if (sentence != null) request.put("sentence", sentence);
        FollowUp f = client.placement("/tasks/follow-up", request, FollowUp.class, "question generator");
        return require(f != null && f.prompt() != null && !f.prompt().isBlank() && f.type() != null, f, "question generator");
    }

    public AnswerEvaluation evaluate(Map<String, Object> request, InterviewTask task, String answer, Map<String, String> chunks) {
        AnswerEvaluation e = client.placement("/evaluate", request, AnswerEvaluation.class, "answer checker");
        String said = plain(answer);
        boolean sound = e != null && e.verdict() != null && e.feedback() != null && e.criteria() != null && e.contradictions() != null && e.differences() != null
                && new HashSet<>(e.criteria().stream().map(AnswerEvaluation.CriterionResult::id).toList()).equals(new HashSet<>(task.criteria().stream().map(InterviewTask.Criterion::id).toList()))
                && e.criteria().stream().allMatch(c -> c.status() != null && (c.sentence() == null || said.contains(plain(c.sentence()))))
                && Stream.concat(e.contradictions().stream(), e.differences().stream()).allMatch(c -> c.sentence() != null && c.source() != null && c.source().quote() != null && said.contains(plain(c.sentence())))
                && (task.grounding() != Grounding.MATERIAL || e.contradictions().stream().allMatch(c -> quoted(c.source(), chunks)));
        return require(sound, e, "answer checker");
    }

    public AnswerEvaluation.Execution run(String taskKey, String code, String language) {
        return client.placement("/run", Map.of("taskKey", taskKey, "code", code, "language", language), AnswerEvaluation.Execution.class, "sandbox");
    }

    static Map<String, Object> project(PlacementProject p) {
        Map<String, Object> project = new HashMap<>(Map.of("id", p.getId().toString(), "name", p.getName(), "summary", p.getSummary(), "technologies", p.getTechnologies()));
        if (p.getContribution() != null) project.put("contribution", p.getContribution());
        if (p.getDocumentation() != null) project.put("documentation", p.getDocumentation());
        return project;
    }

    private static boolean quoted(Evidence e, Map<String, String> chunks) {
        return e != null && e.quote() != null && !e.quote().isBlank() && chunks.getOrDefault(e.chunkId(), "").contains(e.quote());
    }

    /** Without list markers and line breaks, which the reader of a text may drop */
    private static String plain(String text) {
        return text.replaceAll("[^\\p{L}\\p{N}]+", " ").trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static <T> T require(boolean sound, T value, String who) {
        if (sound) return value;
        log.error("The {} returned something inconsistent", who);
        throw new DependencyException(HttpStatus.BAD_GATEWAY, "The " + who + " gave an unusable answer. Nothing was recorded; please try again.");
    }
}

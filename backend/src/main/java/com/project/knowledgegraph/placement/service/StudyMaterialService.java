package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.placement.domain.Importance;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.dto.PlacementViews.StudyMaterial;
import com.project.knowledgegraph.placement.dto.PlacementViews.StudyMaterialItem;
import com.project.knowledgegraph.placement.service.CompetencyProfiles.Entry;
import com.project.knowledgegraph.placement.service.PlacementAi.StudyPage;
import com.project.knowledgegraph.placement.service.PreparationPlanner.ConceptInfo;
import com.project.knowledgegraph.resource.service.ArticleImporter;
import com.project.knowledgegraph.resource.service.ArticleImporter.Article;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Looks for texts on what a role or a job needs and the library has nothing about. This takes a while, so it happens
 * in the background, for one job after the other: the sources are free and ask to be used sparingly.
 */
@Service
public class StudyMaterialService {

    static final int MAX_PAGES = 8;
    private static final int WAITING_JOBS = 50;
    private static final int REMEMBERED = 500;

    private static final Logger log = LoggerFactory.getLogger(StudyMaterialService.class);

    private final OpportunityService opportunities;
    private final CompetencyProfiles profiles;
    private final PlacementGraph graph;
    private final PlacementAi ai;
    private final ArticleImporter importer;
    private final Executor worker;
    /** What happened since the start. What was found is in the graph and outlasts this. */
    private final Map<UUID, Progress> progress = new ConcurrentHashMap<>();

    private static final class Progress {
        private final Map<String, StudyMaterialItem> items = new LinkedHashMap<>();
        private boolean running = true;

        synchronized void set(StudyMaterialItem item) { items.put(item.competencyId(), item); }
        synchronized void done() {
            running = false;
            items.replaceAll((id, i) -> i.state().equals("WAITING") || i.state().equals("SEARCHING") ? item(i.competencyId(), i.competencyName(), "FAILED") : i);
        }
        synchronized boolean running() { return running; }
        synchronized List<StudyMaterialItem> items() { return List.copyOf(items.values()); }
    }

    @Autowired
    public StudyMaterialService(OpportunityService opportunities, CompetencyProfiles profiles, PlacementGraph graph, PlacementAi ai, ArticleImporter importer) {
        this(opportunities, profiles, graph, ai, importer, background());
    }

    StudyMaterialService(OpportunityService opportunities, CompetencyProfiles profiles, PlacementGraph graph, PlacementAi ai, ArticleImporter importer, Executor worker) {
        this.opportunities = opportunities;
        this.profiles = profiles;
        this.graph = graph;
        this.ai = ai;
        this.importer = importer;
        this.worker = worker;
    }

    private static Executor background() {
        ThreadPoolExecutor one = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(WAITING_JOBS), task -> {
            Thread thread = new Thread(task, "study-material");
            thread.setDaemon(true);
            return thread;
        });
        one.allowCoreThreadTimeOut(true);
        return one;
    }

    /** Starts to look for what is missing. Does nothing while this is going on already, or if nothing is missing. */
    public StudyMaterial start(String userId, UUID opportunityId) {
        PlacementOpportunity opportunity = opportunities.require(userId, opportunityId);
        List<Entry> missing = profiles.require(opportunity).entries().stream().filter(StudyMaterialService::lacksMaterial).limit(MAX_PAGES).toList();
        Progress mine = new Progress();
        missing.forEach(e -> mine.set(item(e.competency().id(), e.competency().name(), "WAITING")));
        Progress current = progress.compute(opportunityId, (id, before) -> before != null && before.running() || missing.isEmpty() ? before : mine);
        if (current == mine) {
            try {
                worker.execute(() -> look(userId, opportunityId, missing, mine));
            } catch (RejectedExecutionException e) {
                mine.done();
            }
            if (progress.size() > REMEMBERED) progress.values().removeIf(p -> p != mine && !p.running());
        }
        return status(userId, opportunityId);
    }

    /** A role has no description that a student chose to paste, so its material is looked for without being asked. */
    public void startForRole(String userId, UUID opportunityId) {
        if (opportunities.require(userId, opportunityId).isForRole()) start(userId, opportunityId);
    }

    /** Coding, projects and stories are practised, not read up on; and what is only hinted at can wait. */
    private static boolean lacksMaterial(Entry e) {
        return e.competency().modes().contains(InterviewMode.FUNDAMENTALS) && e.importance() != Importance.OPTIONAL && e.concepts().stream().noneMatch(ConceptInfo::hasMaterial);
    }

    private void look(String userId, UUID opportunityId, List<Entry> missing, Progress mine) {
        int added = 0;
        try {
            for (Entry e : missing) {
                String id = e.competency().id(), name = e.competency().name();
                mine.set(item(id, name, "SEARCHING"));
                try {
                    List<StudyPage> pages = ai.studyPages(name, names(e), List.of(), 1);
                    if (pages.isEmpty()) {
                        mine.set(item(id, name, "NOT_FOUND"));
                        continue;
                    }
                    StudyPage p = pages.get(0);
                    String resource = importer.add(new Article(p.title(), p.url(), p.description(), p.source(), p.licence(), p.text(), p.concept()));
                    mine.set(new StudyMaterialItem(id, name, "ADDED", resource, p.title(), p.url(), p.source(), p.licence()));
                    added++;
                } catch (RuntimeException ex) { // the others may still work
                    log.warn("No study material for {} could be added: {}", id, ex.getClass().getSimpleName());
                    mine.set(item(id, name, "FAILED"));
                }
            }
            if (added > 0) opportunities.analyse(userId, opportunityId, true, "Study material was added for " + added + (added == 1 ? " skill" : " skills"));
        } catch (RuntimeException ex) { // for example because the job was deleted in the meantime
            log.warn("The plan of {} was not updated after study material was added: {}", opportunityId, ex.getClass().getSimpleName());
        } finally {
            mine.done();
        }
    }

    /** What an article may be about: what the graph lacks, and concepts that it has nothing to read about */
    private static List<String> names(Entry e) {
        List<String> names = new ArrayList<>(e.concepts().stream().filter(c -> !c.hasMaterial()).map(ConceptInfo::name).toList());
        names.addAll(e.competency().missingConcepts());
        return names.stream().filter(n -> n.length() <= 200).distinct().limit(40).toList();
    }

    public StudyMaterial status(String userId, UUID opportunityId) {
        PlacementOpportunity opportunity = opportunities.require(userId, opportunityId);
        Progress p = progress.get(opportunityId);
        Map<String, StudyMaterialItem> items = new LinkedHashMap<>();
        if (p != null) p.items().forEach(i -> items.put(i.competencyId(), i));
        profiles.find(opportunity).ifPresent(profile -> {
            Map<String, Map<String, Object>> pages = new LinkedHashMap<>();
            graph.studyPages(profile.concepts().keySet()).forEach(r -> pages.putIfAbsent(String.valueOf(r.get("conceptId")), r));
            for (Entry e : profile.entries()) {
                e.concepts().stream().map(c -> pages.get(c.id())).filter(java.util.Objects::nonNull).findFirst().ifPresent(r -> items.putIfAbsent(e.competency().id(),
                        new StudyMaterialItem(e.competency().id(), e.competency().name(), "ADDED", text(r, "resourceId"), text(r, "title"), text(r, "url"), text(r, "source"), text(r, "licence"))));
            }
        });
        return new StudyMaterial(p != null && p.running(), List.copyOf(items.values()));
    }

    private static StudyMaterialItem item(String id, String name, String state) {
        return new StudyMaterialItem(id, name, state, null, null, null, null, null);
    }

    private static String text(Map<String, Object> row, String key) {
        return row.get(key) == null ? null : String.valueOf(row.get(key));
    }
}

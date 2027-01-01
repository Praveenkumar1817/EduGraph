package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.auth.AuthException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.placement.domain.Importance;
import com.project.knowledgegraph.placement.domain.InterviewMode;
import com.project.knowledgegraph.placement.domain.Level;
import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import com.project.knowledgegraph.placement.dto.JobAnalysis;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Research;
import com.project.knowledgegraph.placement.dto.PlacementViews.OpportunityDetail;
import com.project.knowledgegraph.placement.dto.PlacementViews.OpportunityRequest;
import com.project.knowledgegraph.placement.dto.PlacementViews.StudyMaterial;
import com.project.knowledgegraph.placement.dto.PlacementViews.StudyMaterialItem;
import com.project.knowledgegraph.placement.service.PlacementAi.StudyPage;
import com.project.knowledgegraph.placement.service.RequirementPrioritizer.Priority;
import com.project.knowledgegraph.resource.service.ArticleImporter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import static com.project.knowledgegraph.placement.PlacementFixtures.competency;
import static com.project.knowledgegraph.placement.service.PlacementStack.ANN;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Preparing for a role instead of one job: its profile, and the study material that is looked up for it */
class StudyMaterialServiceTest {

    private final PlacementStack s = new PlacementStack();
    private final ArticleImporter importer = mock(ArticleImporter.class);
    private final List<Runnable> waiting = new ArrayList<>();
    private final StudyMaterialService material = new StudyMaterialService(s.opportunities, s.profiles, s.graph, s.ai, importer, waiting::add);

    private static JobAnalysis.Competency shared(String id, Classification classification, int postings, boolean inTitle) {
        JobAnalysis.Competency c = competency(id, classification);
        return new JobAnalysis.Competency(c.id(), c.name(), c.area(), c.description(), c.dimensions(), c.modes(), c.buildsOn(), c.classification(), c.confidence(), List.of(), postings, inTitle, false,
                List.of(), false, List.of(), List.of(c.name()), postings, postings / 2);
    }

    private static JobAnalysis role(JobAnalysis.Competency... competencies) {
        return new JobAnalysis(List.of(), Arrays.asList(competencies), null, Level.INTERMEDIATE, "No seniority.", "POSTINGS", 20,
                new Research("SOC Analyst", "Himalayas", "https://himalayas.app", 20, null, List.of()));
    }

    private static OpportunityRequest forRole(String title, String description) {
        return new OpportunityRequest(null, title, description, null, null, null, null, null, null, true);
    }

    private static StudyPage page(String concept) {
        return new StudyPage(concept, "About " + concept, "https://en.wikipedia.org/wiki/" + concept, "What it is", "Wikipedia", "CC BY-SA 4.0", "Text.");
    }

    private UUID analysedRole() {
        UUID id = s.opportunities.create(ANN, forRole("SOC Analyst", null)).opportunity().id();
        s.opportunities.analyse(ANN, id, false);
        return id;
    }

    @BeforeEach
    void aRole() {
        when(s.ai.analyseRole(any(), any())).thenReturn(role(shared("siem", Classification.EXPLICIT_MANDATORY, 15, false), shared("networks", Classification.EXPLICIT_MANDATORY, 11, false),
                shared("splunk", Classification.WEAKLY_INFERRED, 4, false)));
        when(s.ai.studyPages(any(), any(), any(), anyInt())).thenAnswer(c -> List.of(page(c.getArgument(0))));
        when(importer.add(any())).thenReturn("res-1");
    }

    // --- the role ---

    @Test
    void aRoleNeedsNoDescriptionAndIsResearched() {
        UUID id = analysedRole();
        OpportunityDetail d = s.opportunities.get(ANN, id);
        assertTrue(d.opportunity().forRole());
        assertNull(d.jobDescription());
        assertEquals("Himalayas", d.requirements().research().source());
        assertFalse(d.stale());
        verify(s.ai, never()).analyse(any(), any(), any());
        assertFalse(s.activityRows.isEmpty(), "a role gets a plan like a job");
    }

    @Test
    void aRoleWithADescriptionIsAContradictionAndARoleCanBecomeAJob() {
        assertThrows(IllegalArgumentException.class, () -> s.opportunities.create(ANN, forRole("SOC Analyst", "Text")));
        UUID id = analysedRole();
        OpportunityRequest rename = new OpportunityRequest(null, "SOC Lead", null, null, null, null, null, null, null);
        assertTrue(s.opportunities.update(ANN, id, rename).opportunity().forRole(), "what is not sent stays");
        OpportunityDetail job = s.opportunities.update(ANN, id, new OpportunityRequest(null, null, "We need Java.", null, null, null, null, null, null));
        assertFalse(job.opportunity().forRole());
        assertTrue(job.stale());
        assertTrue(s.opportunities.update(ANN, id, forRole(null, null)).opportunity().forRole());
    }

    @Test
    void whatCountsForARoleIsHowManyPostingsAskForIt() {
        List<Priority> p = RequirementPrioritizer.prioritize(role(shared("a", Classification.EXPLICIT_MANDATORY, 15, false), shared("b", Classification.EXPLICIT_MANDATORY, 11, false),
                shared("c", Classification.STRONGLY_IMPLIED, 6, false), shared("d", Classification.WEAKLY_INFERRED, 4, false), shared("e", Classification.STRONGLY_IMPLIED, 6, true)));
        assertEquals(List.of(Importance.CRITICAL, Importance.IMPORTANT, Importance.IMPORTANT, Importance.SUPPORTING, Importance.OPTIONAL), p.stream().map(Priority::importance).toList());
        assertEquals("15 of 20 current postings ask for it, 7 as a requirement", p.get(0).reasons().get(0));
    }

    // --- its study material ---

    @Test
    void materialIsAddedForWhatIsMissingAndThePlanFollows() {
        UUID id = analysedRole();
        StudyMaterial started = material.start(ANN, id);
        assertTrue(started.running());
        assertEquals(List.of("siem", "networks"), started.items().stream().map(StudyMaterialItem::competencyId).toList(), "what is only hinted at can wait");
        verifyNoInteractions(importer);

        waiting.remove(0).run();
        StudyMaterial done = material.status(ANN, id);
        assertFalse(done.running());
        assertTrue(done.items().stream().allMatch(i -> i.state().equals("ADDED") && i.licence().equals("CC BY-SA 4.0") && i.url().startsWith("https://")));
        verify(s.ai, times(2)).analyseRole(any(), any());
    }

    @Test
    void itIsLookedForOnceAtATime() {
        UUID id = analysedRole();
        material.start(ANN, id);
        material.start(ANN, id);
        assertEquals(1, waiting.size());
        waiting.remove(0).run();
        material.start(ANN, id);
        assertEquals(1, waiting.size(), "afterwards it can be tried again");
    }

    @Test
    void oneFailureDoesNotStopTheOthers() {
        UUID id = analysedRole();
        when(s.ai.studyPages(eq("SIEM"), any(), any(), anyInt())).thenThrow(new DependencyException(HttpStatus.SERVICE_UNAVAILABLE, "busy"));
        when(s.ai.studyPages(eq("NETWORKS"), any(), any(), anyInt())).thenReturn(List.of());
        material.start(ANN, id);
        waiting.remove(0).run();
        assertEquals(List.of("FAILED", "NOT_FOUND"), material.status(ANN, id).items().stream().map(StudyMaterialItem::state).toList());
        verify(s.ai, times(1)).analyseRole(any(), any());
    }

    @Test
    void aJobThatWasDeletedMeanwhileDoesNoHarm() {
        UUID id = analysedRole();
        material.start(ANN, id);
        s.opportunities.delete(ANN, id);
        assertDoesNotThrow(() -> waiting.remove(0).run());
    }

    @Test
    void onlyRolesAreLookedUpWithoutBeingAsked() {
        PlacementOpportunity job = s.job();
        material.startForRole(ANN, job.getId());
        assertTrue(waiting.isEmpty());
        material.startForRole(ANN, analysedRole());
        assertEquals(1, waiting.size());
    }

    @Test
    void nobodyElseReachesIt() {
        UUID id = analysedRole();
        assertThrows(AuthException.class, () -> material.start("bob", id));
        assertThrows(AuthException.class, () -> material.status("bob", id));
        assertThrows(AuthException.class, () -> material.startForRole("bob", id));
    }

    @Test
    void whatWasFoundEarlierIsShownFromTheGraph() {
        when(s.graph.studyPages(any())).thenReturn(List.of(java.util.Map.of("conceptId", "c1", "resourceId", "res-9", "title", "Java", "url", "https://en.wikipedia.org/wiki/Java", "source", "Wikipedia", "licence", "CC BY-SA 4.0")));
        StudyMaterial found = material.status(ANN, s.job().getId());
        assertFalse(found.running());
        assertEquals("res-9", found.items().get(0).resourceId());
    }

    @Test
    void competenciesWithoutFundamentalsAreNotReadUpOn() {
        when(s.ai.analyseRole(any(), any())).thenReturn(role(new JobAnalysis.Competency("dsa", "DSA", "A", "d", competency("dsa", Classification.EXPLICIT_MANDATORY).dimensions(), List.of(InterviewMode.DSA), List.of(),
                Classification.EXPLICIT_MANDATORY, 0.9, List.of(), 15, false, false, List.of(), false, List.of(), List.of(), 15, 10)));
        assertTrue(material.start(ANN, analysedRole()).items().isEmpty());
        assertTrue(waiting.isEmpty());
    }
}

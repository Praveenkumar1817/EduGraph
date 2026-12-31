package com.project.knowledgegraph.placement.service;

import com.project.knowledgegraph.auth.AuthException;
import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.DependencyException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.placement.domain.*;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Status;
import com.project.knowledgegraph.placement.dto.AnswerEvaluation.Verdict;
import com.project.knowledgegraph.placement.dto.JobAnalysis.Classification;
import com.project.knowledgegraph.placement.dto.PlacementViews.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static com.project.knowledgegraph.placement.PlacementFixtures.*;
import static com.project.knowledgegraph.placement.service.PlacementStack.ANN;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Jobs, their analysis, plans and projects */
class OpportunityServiceTest {

    private final PlacementStack s = new PlacementStack();

    private static OpportunityRequest request(String title, String description, String url, LocalDate date) {
        return new OpportunityRequest("Acme", title, description, url, date, null, null, null, null);
    }

    @Test
    void aJobIsCreatedAndUpdated() {
        OpportunityDetail d = s.opportunities.create(ANN, request("  Backend   Engineer ", JD, null, LocalDate.now().plusDays(3)));
        assertEquals("Backend Engineer", d.opportunity().title());
        assertEquals(3, d.opportunity().daysLeft());
        assertFalse(d.opportunity().analysed());
        assertNull(d.opportunity().readiness(), "nothing is claimed before the analysis");
        UUID id = d.opportunity().id();
        assertEquals("Lead", s.opportunities.update(ANN, id, request("Lead", null, null, null)).opportunity().title());
        assertEquals(JD, s.opportunities.get(ANN, id).jobDescription(), "what is not sent stays");
        assertEquals(1, s.opportunities.list(ANN).size());
        assertTrue(s.opportunities.list("bob").isEmpty());
        s.opportunities.delete(ANN, id);
        assertThrows(ResourceNotFoundException.class, () -> s.opportunities.get(ANN, id));
    }

    @Test
    void badInputIsRefused() {
        for (OpportunityRequest r : List.of(request(null, JD, null, null), request("Dev", null, null, null), request("Dev", "x".repeat(OpportunityService.MAX_DESCRIPTION + 1), null, null),
                request("Dev", JD, null, LocalDate.now().minusDays(1)), new OpportunityRequest(null, "Dev", JD, null, null, 5, null, null, null), request("Dev", "a\0b", null, null))) {
            assertThrows(IllegalArgumentException.class, () -> s.opportunities.create(ANN, r));
        }
        assertTrue(s.opportunityRows.isEmpty());
    }

    @Test
    void anInterviewThatIsOverCanStillBeEdited() {
        PlacementOpportunity o = opportunity(ANN);
        LocalDate past = LocalDate.now().minusDays(2);
        o.schedule(past, 60, List.of());
        s.opportunityRows.put(o.getId(), o);
        assertEquals("Lead", s.opportunities.update(ANN, o.getId(), request("Lead", null, null, past)).opportunity().title());
    }

    @Test
    void thePageIsOnlyReadWithoutAPastedText() {
        when(s.pages.fetch("https://jobs.example.com/1")).thenReturn("Text of the page");
        s.opportunities.create(ANN, request("Dev", JD, "https://jobs.example.com/1", null));
        verifyNoInteractions(s.pages);
        assertEquals("Text of the page", s.opportunities.create(ANN, request("Dev", null, "https://jobs.example.com/1", null)).jobDescription());
    }

    @Test
    void anUnchangedDescriptionIsAnalysedOnce() {
        PlacementOpportunity o = s.job();
        OpportunityDetail d = s.opportunities.analyse(ANN, o.getId(), false);
        verify(s.ai, times(1)).analyse(any(), any(), any());
        assertEquals(1, d.requirements().version());
        assertFalse(d.stale());
        assertTrue(s.opportunities.update(ANN, o.getId(), request(null, JD + " Kafka is required.", null, null)).stale());
        s.analysed(competency("kafka", Classification.EXPLICIT_MANDATORY));
        assertEquals(2, s.opportunities.analyse(ANN, o.getId(), false).requirements().version());
        assertEquals(2, s.opportunities.get(ANN, o.getId()).history().size());
        s.opportunities.analyse(ANN, o.getId(), true);
        assertEquals(2, s.analysisRows.size(), "the same result is no new version");
    }

    @Test
    void aFailedAnalysisLeavesEverythingAsItWas() {
        PlacementOpportunity o = opportunity(ANN);
        s.opportunityRows.put(o.getId(), o);
        doThrow(new DependencyException(HttpStatus.BAD_GATEWAY, "unusable")).when(s.ai).analyse(any(), any(), any());
        assertThrows(DependencyException.class, () -> s.opportunities.analyse(ANN, o.getId(), false));
        assertTrue(s.analysisRows.isEmpty() && s.activityRows.isEmpty());
        assertThrows(ConflictException.class, () -> s.opportunities.readiness(ANN, o.getId()));
    }

    @Test
    void readinessStartsWithoutAnyClaim() {
        PlacementOpportunity o = s.job();
        ReadinessDetail r = s.opportunities.readiness(ANN, o.getId());
        assertEquals(CompetencyState.INSUFFICIENT_EVIDENCE, r.readiness().state());
        assertEquals(2, r.readiness().required());
        for (Competency c : s.opportunities.competencies(ANN, o.getId())) {
            assertNull(c.abilityPct());
            assertFalse(c.reasons().isEmpty());
        }
    }

    @Test
    void nobodyElseSeesOrChangesIt() {
        UUID id = s.job().getId(), activity = s.activityRows.keySet().iterator().next();
        for (Executable e : List.<Executable>of(() -> s.opportunities.get("bob", id), () -> s.opportunities.update("bob", id, request("X1", null, null, null)), () -> s.opportunities.delete("bob", id),
                () -> s.opportunities.analyse("bob", id, true), () -> s.opportunities.requirements("bob", id), () -> s.opportunities.competencies("bob", id), () -> s.opportunities.readiness("bob", id),
                () -> s.opportunities.plan("bob", id), () -> s.opportunities.refreshPlan("bob", id), () -> s.opportunities.studyGoal("bob", id), () -> s.plans.complete("bob", activity))) {
            assertThrows(AuthException.class, e);
        }
        assertTrue(s.opportunities.evidence("bob", "java").isEmpty());
    }

    // --- plan ---

    @Test
    void aRefreshWithoutNewsChangesNothing() {
        UUID id = s.job().getId();
        List<UUID> before = s.opportunities.plan(ANN, id).planned().stream().map(Activity::id).toList();
        assertFalse(before.isEmpty());
        Plan after = s.opportunities.refreshPlan(ANN, id);
        assertEquals(before, after.planned().stream().map(Activity::id).toList());
        assertEquals(1, after.revisions().size());
    }

    @Test
    void thePlanAdaptsKeepsWhatIsDoneAndExplainsTheChange() {
        UUID id = s.job().getId();
        Activity done = s.opportunities.plan(ANN, id).planned().get(0);
        assertEquals(PreparationActivity.Status.COMPLETED, s.plans.complete(ANN, done.id()).status());
        assertEquals(CompetencyState.INSUFFICIENT_EVIDENCE, s.opportunities.readiness(ANN, id).readiness().state(), "ticking something off proves nothing");
        s.analysed(competency("kafka", Classification.EXPLICIT_MANDATORY));
        s.opportunities.analyse(ANN, id, true);
        Plan plan = s.opportunities.plan(ANN, id);
        assertTrue(plan.closed().stream().anyMatch(a -> a.id().equals(done.id()) && a.status() == PreparationActivity.Status.COMPLETED));
        assertTrue(plan.planned().stream().anyMatch(a -> "kafka".equals(a.competencyId())));
        Revision latest = plan.revisions().get(0);
        assertTrue(latest.changes().stream().anyMatch(c -> c.startsWith("Added: ")) && latest.changes().stream().anyMatch(c -> c.startsWith("Removed: ")), latest::toString);
    }

    @Test
    void anInterviewCompletesWhatItPractised() {
        PlacementOpportunity o = s.job();
        s.answersAre(evaluation(Verdict.CORRECT_COMPLETE, Status.MET, Status.MET, Status.MET));
        Interview i = s.interviews.start(ANN, o.getId(), new StartInterview(InterviewMode.FUNDAMENTALS, List.of("java"), null, null, null));
        s.interviews.answer(ANN, i.id(), new Answer(i.turns().get(0).id(), "My sentence.", null, null));
        s.interviews.complete(ANN, i.id());
        assertTrue(s.opportunities.plan(ANN, o.getId()).closed().stream().anyMatch(a -> "java".equals(a.competencyId()) && a.status() == PreparationActivity.Status.COMPLETED));
        assertTrue(s.opportunities.plan(ANN, o.getId()).revisions().get(0).changes().stream().anyMatch(c -> c.startsWith("Completed: ")));
        assertTrue(s.opportunities.plan(ANN, o.getId()).planned().stream().anyMatch(a -> "dbms".equals(a.competencyId())));
    }

    // --- projects ---

    @Test
    void aProjectIsStoredAsTheStudentDescribesIt() {
        Project p = s.projects.create(ANN, new ProjectRequest("EduGraph", "A learning platform.", null, List.of("Java", " ", "Java"), null));
        assertNull(p.contribution(), "nothing is made up");
        assertEquals(List.of("Java"), p.technologies());
        Project with = s.projects.upload(ANN, p.id(), new MockMultipartFile("file", "..\\notes.md", "text/plain", "It uses Neo4j.".getBytes(StandardCharsets.UTF_8)));
        assertEquals("notes.md", with.documentName());
        assertEquals("It uses Neo4j.", with.documentation());
        assertThrows(IllegalArgumentException.class, () -> s.projects.create(ANN, new ProjectRequest("X", " ", null, null, null)));
        for (MockMultipartFile bad : List.of(new MockMultipartFile("file", "a.exe", null, new byte[]{1}), new MockMultipartFile("file", "a.txt", null, new byte[0]), new MockMultipartFile("file", "a.pdf", null, "no pdf".getBytes()),
                new MockMultipartFile("file", "a.txt", null, new byte[ProjectService.MAX_DOCUMENT_BYTES + 1]))) {
            assertThrows(IllegalArgumentException.class, () -> s.projects.upload(ANN, p.id(), bad));
        }
        for (Executable e : List.<Executable>of(() -> s.projects.update("bob", p.id(), new ProjectRequest("X", "Y", null, null, null)), () -> s.projects.delete("bob", p.id()),
                () -> s.projects.upload("bob", p.id(), new MockMultipartFile("file", "a.txt", null, "x".getBytes())))) {
            assertThrows(AuthException.class, e);
        }
        assertTrue(s.projects.list("bob").isEmpty());
    }

    // --- job pages ---

    @Test
    void onlyPublicAddressesAreOpened() throws Exception {
        for (String local : List.of("127.0.0.1", "10.1.2.3", "192.168.1.1", "172.16.0.1", "169.254.169.254", "0.0.0.0", "100.64.0.1", "::1", "fd00::1", "fe80::1", "::ffff:127.0.0.1", "64:ff9b::7f00:1", "224.0.0.1")) {
            assertFalse(JobPageFetcher.isPublic(InetAddress.getByName(local)), local);
        }
        for (String open : List.of("93.184.216.34", "2606:2800:220:1::1")) assertTrue(JobPageFetcher.isPublic(InetAddress.getByName(open)), open);
        for (String address : List.of("http://localhost/x", "http://127.0.0.1:8081/api", "file:///etc/passwd", "ftp://example.com", "http://user@example.com", "https://example.com:8443", "nonsense", "http://[::1]/")) {
            assertThrows(IllegalArgumentException.class, () -> new JobPageFetcher().fetch(address), address);
        }
    }
}

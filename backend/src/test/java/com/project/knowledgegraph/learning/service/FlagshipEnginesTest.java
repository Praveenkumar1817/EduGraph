package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.curriculum.service.CurriculumIntelligenceService;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class FlagshipEnginesTest {

    @Test
    void gapDiagnosisBuildsCausalRootCauseMessage() {
        List<Map<String, Object>> causes = List.of(
                Map.of("name", "Recursion", "masteryPct", 25),
                Map.of("name", "State Transition Modelling", "masteryPct", 38)
        );
        String msg = GapDiagnosisService.buildCausalMessage("Dynamic Programming", 32, 95, causes);
        assertTrue(msg.contains("Dynamic Programming"));
        assertTrue(msg.contains("Recursion (25%)"));
        assertTrue(msg.contains("State Transition Modelling (38%)"));
    }

    @Test
    void curriculumEngineParsesMultiSubjectSemesterSyllabus() {
        String sample = """
                Subject: CS3401 Operating Systems
                Unit 1: Process Scheduling (CO1)
                Unit 2: Deadlocks & Banker's Algorithm (CO2)
                Assessment: 2 Internals + End-Sem Exam

                Subject: CS3492 Database Management Systems
                Unit 1: Relational Model (CO1)
                Unit 2: Two-Phase Locking (CO3)
                """;
        List<CurriculumIntelligenceService.ParsedSubject> subjects =
                CurriculumIntelligenceService.parseSemesterSubjects(sample);

        assertEquals(2, subjects.size());
        assertEquals("CS3401 Operating Systems", subjects.get(0).title());
        assertEquals(2, subjects.get(0).topics().size());
        assertTrue(subjects.get(0).courseOutcomes().contains("CO2"));
        assertEquals(2, subjects.get(1).topics().size());
    }

    @Test
    void whatIfSimulatorProjectsMasteryAndOutperformsCramming() {
        List<WhatIfSimulatorService.SimNode> nodes = List.of(
                new WhatIfSimulatorService.SimNode("p1", "Recursion", 0.25, 1.0, 5.0, 2.0, 15, 2, List.of()),
                new WhatIfSimulatorService.SimNode("t1", "Dynamic Programming", 0.20, 1.0, 6.0, 2.0, 20, 0, List.of("p1"))
        );

        Map<String, Object> rootFirst = WhatIfSimulatorService.simulateOnState(nodes, "ROOT_CAUSE_FIRST", 30, 7, "t1");
        Map<String, Object> cram = WhatIfSimulatorService.simulateOnState(nodes, "EXAM_CRAM", 30, 7, "t1");

        long rootMastery = ((Number) rootFirst.get("projectedMasteryPct")).longValue();
        long cramMastery = ((Number) cram.get("projectedMasteryPct")).longValue();
        assertTrue(rootMastery > 22, "Root-cause strategy should raise projected mastery");
        assertTrue(rootMastery >= cramMastery, "Root-cause strategy should match or outperform cramming");
        assertFalse(((List<?>) rootFirst.get("revisionSchedule")).isEmpty());
    }

    @Test
    void diagnosticSessionInitializesBinarySearchAtMedian() {
        List<Map<String, Object>> ordered = List.of(
                Map.of("id", "c1", "name", "Basics"),
                Map.of("id", "c2", "name", "Recursion"),
                Map.of("id", "c3", "name", "Trees"),
                Map.of("id", "c4", "name", "DP"),
                Map.of("id", "c5", "name", "Graphs")
        );
        DiagnosticAssessmentService.DiagnosticSession session =
                new DiagnosticAssessmentService.DiagnosticSession("s1", "u1", ordered);
        assertEquals(0, session.low);
        assertEquals(4, session.high);
        assertEquals(2, session.currentMid);
        assertEquals(5, session.maxQuestions);
    }
}

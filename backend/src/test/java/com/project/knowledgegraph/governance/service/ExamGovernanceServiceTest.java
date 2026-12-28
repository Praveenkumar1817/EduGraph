package com.project.knowledgegraph.governance.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ExamGovernanceServiceTest {

    @Test
    void detectsOutOfSyllabusOrphanThreshold() {
        assertTrue(ExamGovernanceService.isInSyllabus(0.86));
        assertTrue(ExamGovernanceService.isInSyllabus(0.93));
        assertFalse(ExamGovernanceService.isInSyllabus(0.859));
        assertFalse(ExamGovernanceService.isInSyllabus(0.42));
    }

    @Test
    void classifiesBloomsTaxonomyAndHigherOrderThinking() {
        assertEquals("Create", ExamGovernanceService.classifyBloomsLevel("Design a deadlock-free scheduler."));
        assertEquals("Evaluate", ExamGovernanceService.classifyBloomsLevel("Justify the use of 2PL over timestamping."));
        assertEquals("Analyze", ExamGovernanceService.classifyBloomsLevel("Compare B+ Trees and Hash Indexes."));
        assertEquals("Apply", ExamGovernanceService.classifyBloomsLevel("Trace Banker's algorithm for this state."));
        assertEquals("Understand", ExamGovernanceService.classifyBloomsLevel("Explain virtual memory paging."));
        assertEquals("Remember", ExamGovernanceService.classifyBloomsLevel("What is a semaphore?"));

        assertTrue(ExamGovernanceService.isHigherOrderBloom("Analyze"));
        assertFalse(ExamGovernanceService.isHigherOrderBloom("Understand"));
    }

    @Test
    void buildsBlueprintWarningsForLowHotMissingCosAndOrphans() {
        List<String> warnings = ExamGovernanceService.buildBlueprintWarnings(25, 40, List.of("CO3", "CO5"), 2);
        assertEquals(3, warnings.size());
        assertTrue(warnings.get(0).contains("25%"));
        assertTrue(warnings.get(1).contains("CO3, CO5"));
        assertTrue(warnings.get(2).contains("2 Out-of-Syllabus"));

        List<String> clean = ExamGovernanceService.buildBlueprintWarnings(55, 40, List.of(), 0);
        assertTrue(clean.isEmpty());
    }

    @Test
    void handlesEmptySyllabusAndQuestionInputsSafely() {
        assertTrue(ExamGovernanceService.parseSyllabusUnits("").isEmpty());
        assertTrue(ExamGovernanceService.parseSyllabusUnits(null).isEmpty());
        assertTrue(ExamGovernanceService.parseQuestions("   ").isEmpty());
        assertTrue(ExamGovernanceService.parseQuestions(null).isEmpty());

        assertEquals(10, ExamGovernanceService.extractMarks("Q1. Explain B-Trees [10 Marks]"));
        assertEquals(5, ExamGovernanceService.extractMarks("Q2. Define ACID properties."));
    }
}

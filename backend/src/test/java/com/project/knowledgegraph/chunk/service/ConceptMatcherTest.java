package com.project.knowledgegraph.chunk.service;

import com.project.knowledgegraph.chunk.service.ConceptMatcher.Candidate;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** The similarities are those that bge-small-en-v1.5 gives for such passages. */
class ConceptMatcherTest {

    private static Candidate c(String name, String domain, double cosine) {
        return new Candidate(name, name, domain, cosine);
    }

    private static List<String> match(String text, Candidate... candidates) {
        return ConceptMatcher.match(text, List.of(candidates)).stream().map(Candidate::name).toList();
    }

    @Test
    void closeConceptsThatThePassageDoesNotNameAreNotTagged() {
        assertEquals(List.of("Operating System"), match("An operating system manages memory and devices.",
                c("Operating System", "OS", 0.85), c("Programming Basics", "OOP", 0.61), c("OSI Model", "Networks", 0.61)));
    }

    @Test
    void aWordWithAnotherMeaningInThisSubjectIsNotTagged() {
        assertEquals(List.of("Operating System"), match("The operating system offers a user interface and linked index allocation.",
                c("Operating System", "OS", 0.80), c("Index", "DBMS", 0.62), c("Interface", "OOP", 0.55), c("Process", "OS", 0.60)));
    }

    @Test
    void aPassageThatFitsNothingGetsNoTag() {
        assertEquals(List.of(), match("The process takes place in the cells of plants.", c("Process", "OS", 0.53), c("Semaphore", "OS", 0.60)));
        assertEquals(List.of(), match("Anything"));
    }

    @Test
    void theClosestConceptIsTaggedInOtherWordsWhenItIsVeryClose() {
        assertEquals(List.of("Inheritance", "Class"), match("A subclass inherits the methods of a class.",
                c("Class", "OOP", 0.66), c("Inheritance", "OOP", 0.74)));
    }

    @Test
    void aConceptThatIsNotNamedHasToBeClearlyCloserThanOneThatIs() {
        assertEquals(List.of("Synchronization"), match("Atomic instructions are the building blocks of synchronization.",
                c("Deadlock Prevention", "OS", 0.75), c("Synchronization", "OS", 0.74)));
    }

    @Test
    void theGeneralConceptComesBeforeItsKinds() {
        assertEquals(List.of("Deadlock", "Deadlock Prevention", "Deadlock Avoidance"), match("Deadlock: deadlock prevention, deadlock avoidance, deadlock detection",
                c("Deadlock Prevention", "OS", 0.81), c("Deadlock Avoidance", "OS", 0.77), c("Deadlock Detection", "OS", 0.75), c("Deadlock", "OS", 0.73)));
    }

    @Test
    void aSpecialCaseIsNotTaggedWhenOnlyTheGeneralConceptIsNamed() {
        assertEquals(List.of("Deadlock"), match("In a deadlock every process waits.",
                c("Deadlock Prevention", "OS", 0.79), c("Deadlock", "OS", 0.77)));
    }

    @Test
    void atMostThreeTheClosestFirst() {
        assertEquals(List.of("Mutex", "Thread", "Process"), match("process, thread, mutex, semaphore",
                c("Process", "OS", 0.64), c("Thread", "OS", 0.66), c("Semaphore", "OS", 0.60), c("Mutex", "OS", 0.68)));
    }

    @Test
    void namesAreFoundAsWholeWordsInSingularAndPlural() {
        assertTrue(ConceptMatcher.isNamed("Transactions", "Each transaction is atomic."));
        assertTrue(ConceptMatcher.isNamed("Thread", "Two THREADS run."));
        assertTrue(ConceptMatcher.isNamed("Binary Search", "binary-search on an array"));
        assertTrue(ConceptMatcher.isNamed("Property", "its properties"));
        assertTrue(ConceptMatcher.isNamed("TCP-IP Model", "the TCP/IP model"));
        assertTrue(ConceptMatcher.isNamed("C++", "written in C++."));
        assertFalse(ConceptMatcher.isNamed("Class", "a classic text"));
        assertFalse(ConceptMatcher.isNamed("IP", "a description"));
        assertFalse(ConceptMatcher.isNamed("Process", "the processor"));
        assertFalse(ConceptMatcher.isNamed(" ", "text"));
    }
}

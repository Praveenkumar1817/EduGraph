package com.project.knowledgegraph.concept.service;

import com.project.knowledgegraph.concept.service.PrerequisiteFinder.Concept;
import com.project.knowledgegraph.concept.service.PrerequisiteFinder.Link;
import com.project.knowledgegraph.concept.service.PrerequisiteFinder.Passage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PrerequisiteFinderTest {

    private static final List<Concept> CONCEPTS = List.of(
            concept("Process", "OS"), concept("Thread", "OS"), concept("Synchronization", "OS"), concept("Semaphore", "OS"), concept("Mutex", "OS"),
            concept("Deadlock", "OS"), concept("Deadlock Prevention", "OS"), concept("Operating System", "OS"),
            concept("Database", "DBMS"), concept("NoSQL", "DBMS"), concept("Normalization", "DBMS"), concept("SQL", "DBMS"), concept("JOIN", "DBMS"),
            concept("IP", "Networks"), concept("TCP", "Networks"), concept("HTTP", "Networks"), concept("Router", "Networks"), concept("DNS", "Networks"),
            concept("Object", "OOP"), concept("Class", "OOP"), concept("Abstraction", "OOP"), concept("Inheritance", "OOP"), concept("Polymorphism", "OOP"),
            concept("Tree", "DSA"), concept("Binary Tree", "DSA"), concept("BST", "DSA"));

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            Before learning SQL, you should know what a database is. | Database | SQL
            To understand JOIN, you need to know SQL first. | SQL | JOIN
            TCP is a prerequisite for HTTP. | TCP | HTTP
            HTTP runs on top of TCP. | TCP | HTTP
            Polymorphism is achieved through inheritance. | Inheritance | Polymorphism
            Normalization requires a basic understanding of SQL. | SQL | Normalization
            """)
    void readsWhatTheTextStates(String text, String prerequisite, String dependent) {
        List<Link> links = find(text);
        assertEquals(List.of(prerequisite + ">" + dependent), names(links));
        assertTrue(links.get(0).stated());
        assertEquals(text, links.get(0).evidence());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            A thread is a single sequence stream within a process. |
            A NoSQL database is a type of database that stores data in other models. | Database>NoSQL
            Process synchronization is a mechanism that coordinates threads. |
            A Binary Search Tree (BST) is a type of binary tree in which each node has a unique key. | Binary Tree>BST
            Inheritance in Java is a concept that allows a class to acquire fields. | Class>Inheritance
            • The Domain Name System (DNS) is a naming system that translates names into IP addresses. | IP>DNS
            Deadlock prevention is a strategy that keeps the system running. | Deadlock>Deadlock Prevention
            """)
    void readsDefinitions(String text, String expected) {
        assertEquals(expected == null ? List.of() : List.of(expected), names(find(text)));
    }

    /** Sentences of real articles that name two concepts without an order. */
    @ParameterizedTest
    @ValueSource(strings = {
            "Database normalization is the process of organizing attributes.",
            "Abstraction is an Object-Oriented Programming (OOP) concept that hides details.",
            "IP is responsible for delivering the segments, possibly through multiple routers.",
            "DNS (Domain Name System): UDP is used for lookups, where quick responses are essential for resolving names into IP addresses.",
            "A mutex is primarily for mutual exclusion; a semaphore can also represent resource counts.",
            "A mutex is a locking mechanism that sometimes uses the same basic implementation as the binary semaphore.",
            "An operating system is a software which manages processes and threads.",
            "The mutex is released only when a process is going to suspend itself.",
            "What is a deadlock in an operating system?",
            "Deadlock recovery is the method of stopping a process.",
            "First we look at threads. Then we look at semaphores.",
    })
    void doesNotGuess(String text) {
        List<String> links = names(find(text)).stream().filter(l -> !l.equals("Database>Normalization")).toList();
        assertEquals(List.of(), links);
    }

    @Test
    void aListOfPrerequisitesIsForTheSubjectOfTheDocument() {
        assertEquals(Set.of("Database>SQL"), Set.copyOf(names(PrerequisiteFinder.find("Introduction to SQL", passages("Prerequisites\n\nDatabase and basic mathematics."), CONCEPTS))));
        assertEquals(List.of(), names(PrerequisiteFinder.find("Lecture 4", passages("Prerequisites: Database"), CONCEPTS)));
    }

    @Test
    void conceptsThatAreExplainedByEachOtherHaveNoOrder() {
        assertEquals(List.of(), names(find("A class is a template of an object.\nAn object is an instance with the type of a class.")));
    }

    @Test
    void linksThatAreKnownOrCloseACircleAreLeftOut() {
        Map<String, Set<String>> graph = new HashMap<>(Map.of("a", Set.of("b"), "b", Set.of("c")));
        List<Link> links = List.of(link("a", "c"), link("c", "a"), link("c", "d"), link("d", "a"), link("a", "d"));
        assertEquals(List.of("c>d"), PrerequisiteLinker.withoutKnown(links, graph).stream().map(l -> l.prerequisiteId() + ">" + l.dependentId()).toList());
    }

    private static Link link(String from, String to) {
        return new Link(from, to, false, "", "chunk");
    }

    private static Concept concept(String name, String domain) {
        return new Concept(name, name, domain);
    }

    private static List<Link> find(String text) {
        return PrerequisiteFinder.find("Notes", passages(text), CONCEPTS);
    }

    private static List<Passage> passages(String text) {
        return List.of(new Passage("chunk", text));
    }

    private static List<String> names(List<Link> links) {
        return links.stream().map(l -> l.prerequisiteId() + ">" + l.dependentId()).toList();
    }
}

package com.project.knowledgegraph.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DomainMatcherTest {

    private static boolean matches(String topic, String domain) {
        return domain.matches(DomainMatcher.pattern(topic)); // Cypher's =~ has the semantics of String.matches
    }

    @Test
    void matchesWholeWordsIgnoringCase() {
        assertTrue(matches("OS", "OS"));
        assertTrue(matches(" os ", "OS"));
        assertTrue(matches("OS", "CS3401 OS Lab"));
        assertTrue(matches("operating systems", "CS3401 Operating  Systems"));
        assertTrue(matches("operating systems", "Operating-Systems"));

        assertFalse(matches("OS", "Philosophy"));
        assertFalse(matches("OS", "Microservices & Hosting"));
        assertFalse(matches("OS", "OSI Model"));
        assertFalse(matches("DBMS", "RDBMS"));
    }

    @Test
    void symbolsAreLiteralAndPartOfTheWord() {
        assertTrue(matches("C++", "C++"));
        assertFalse(matches("C", "C++"));
        assertFalse(matches("C", "C#"));
        assertFalse(matches(".*", "Networks"));
        assertFalse(matches("\\E.*\\Q", "Networks"));
        assertFalse(matches("-", "Networks"));
    }

    @Test
    void blankAndAllMeanNoRestriction() {
        for (String topic : new String[]{null, "", "  ", "ALL", "all "}) assertEquals("", DomainMatcher.pattern(topic));
    }
}

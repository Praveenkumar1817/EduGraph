package com.project.knowledgegraph.resource.service;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PdfChunkCleaningTest {

    @Test
    void stripsRepeatingHeadersPageNumbersUrlsAndTocDotLeaders() {
        List<String> rawPages = List.of(
                """
                CS3492 Database Management Systems
                Page 1 of 4
                1.1 Relational Model ........... 3
                A relational database organizes data into tables with rows and columns.
                https://example.com/notes @dataengineeringtamil
                - 1 -
                """,
                """
                CS3492 Database Management Systems
                Page 2 of 4
                Two-Phase Locking (2PL) guarantees conflict serializability across concurrent transac-
                tions.
                www.example.org/dbms
                2
                """,
                """
                CS3492 Database Management Systems
                Page 3 of 4
                B+ Trees keep all data pointers at leaf nodes for fast range scans.
                3 / 4
                """
        );

        List<String> cleaned = PdfProcessingService.cleanExtractedPages(rawPages, "CS3492 Database Management Systems");
        assertEquals(3, cleaned.size());

        String allCleaned = String.join("\n", cleaned);
        assertFalse(allCleaned.contains("CS3492 Database Management Systems"));
        assertFalse(allCleaned.contains("Page 1 of 4"));
        assertFalse(allCleaned.contains("https://example.com"));
        assertFalse(allCleaned.contains("@dataengineeringtamil"));
        assertFalse(allCleaned.contains("1.1 Relational Model ........... 3"));
        assertFalse(allCleaned.contains("www.example.org"));

        assertTrue(cleaned.get(0).contains("A relational database organizes data into tables"));
        assertTrue(cleaned.get(1).contains("concurrent transactions."));
        assertTrue(cleaned.get(2).contains("B+ Trees keep all data pointers at leaf nodes"));
    }
}

package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.resource.service.AiServiceClient;
import com.project.knowledgegraph.resource.service.ArticleImporter;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.Test;
import org.springframework.data.neo4j.core.Neo4jClient;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class StudyGuideServiceTest {

    @Test
    void groupsCleanPassagesByResourceAndIncludesPrerequisitesAndReferenceGuide() {
        Neo4jClient graph = StubNeo4jClient.answering((cypher, params) -> {
            if (cypher.contains("AS estimatedMinutes")) {
                return List.of(Map.of(
                        "id", "deadlock",
                        "name", "Deadlock",
                        "domain", "OS",
                        "description", "A set of blocked processes holding resources and waiting for others.",
                        "estimatedMinutes", 15,
                        "pMastery", 0.35,
                        "stability", 1.0));
            }
            if (cypher.contains("AS hasMaterial")) {
                return List.of(Map.of(
                        "id", "process",
                        "name", "Process",
                        "domain", "OS",
                        "pMastery", 0.45,
                        "hasMaterial", true));
            }
            if (cypher.contains("[:PREREQUISITE_OF]->(nxt:Concept)")) {
                return List.of(Map.of("id", "banker", "name", "Banker's Algorithm", "domain", "OS"));
            }
            if (cypher.contains("AS chunk_id")) {
                return List.of(
                        Map.of(
                                "chunk_id", "ch-5",
                                "content", "Home Whiteboard Practice Code Quick Guide Resources Discussion Deadlock prevention breaks one of the four Coffman conditions. Print Page Previous Next Advertisements",
                                "resource_id", "res-1",
                                "resource_title", "OS Lecture Notes",
                                "resource_type", "PDF",
                                "resource_url", "/api/files/os.pdf",
                                "section_title", "Unit 3",
                                "page_number", 5),
                        Map.of(
                                "chunk_id", "ch-2",
                                "content", "Deadlock requires mutual exclusion, hold and wait, no preemption, and circular wait.",
                                "resource_id", "res-1",
                                "resource_title", "OS Lecture Notes",
                                "resource_type", "PDF",
                                "resource_url", "/api/files/os.pdf",
                                "section_title", "Unit 3",
                                "page_number", 2));
            }
            return List.of();
        });

        AiServiceClient ai = mock(AiServiceClient.class);
        when(ai.fetchPlacementStudyGuide(isNull(), eq("Deadlock"), eq("OS")))
                .thenReturn(Map.of("found", true, "topics", List.of(Map.of("id", "deadlocks", "name", "Deadlock"))));
        ArticleImporter importer = mock(ArticleImporter.class);

        StudyGuideService service = new StudyGuideService(graph, ai, importer);
        Map<String, Object> guide = service.buildStudyGuide("ann", "deadlock");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> sources = (List<Map<String, Object>>) guide.get("sources");
        assertEquals(1, sources.size());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> passages = (List<Map<String, Object>>) sources.get(0).get("passages");
        assertEquals(2, passages.size());
        assertEquals(2, passages.get(0).get("pageNumber"), "passages should be sorted by page number");
        assertEquals(5, passages.get(1).get("pageNumber"));
        assertFalse(String.valueOf(passages.get(1).get("content")).contains("Home Whiteboard"));
        assertFalse(String.valueOf(passages.get(1).get("content")).contains("Print Page Previous Next Advertisements"));

        @SuppressWarnings("unchecked")
        List<String> takeaways = (List<String>) guide.get("keyTakeaways");
        assertFalse(takeaways.isEmpty());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> prereqs = (List<Map<String, Object>>) guide.get("prerequisites");
        assertEquals(1, prereqs.size());
        assertEquals(true, prereqs.get(0).get("needsWork"));
        assertEquals(true, ((Map<?, ?>) guide.get("referenceGuide")).get("found"));
    }

    @Test
    void fetchAndImportMaterialAddsOpenSourceArticleAndReloadsGuide() {
        Neo4jClient graph = StubNeo4jClient.answering((cypher, params) -> {
            if (cypher.contains("AS estimatedMinutes")) {
                return List.of(Map.of(
                        "id", "rest",
                        "name", "REST API Design",
                        "domain", "Engineering",
                        "description", "",
                        "estimatedMinutes", 10,
                        "pMastery", 0.2,
                        "stability", 1.0));
            }
            return List.of();
        });

        AiServiceClient ai = mock(AiServiceClient.class);
        when(ai.fetchPlacementStudyGuide(any(), any(), any())).thenReturn(Map.of("found", false, "topics", List.of()));
        when(ai.fetchStudyPages(eq("REST API Design"), anyList(), anyList(), eq(1)))
                .thenReturn(List.of(Map.of(
                        "title", "REST",
                        "url", "https://en.wikipedia.org/wiki/REST",
                        "description", "Representational state transfer",
                        "source", "Wikipedia",
                        "licence", "CC BY-SA 4.0",
                        "text", "REST defines architectural constraints for web services.",
                        "concept", "REST API Design")));
        ArticleImporter importer = mock(ArticleImporter.class);
        when(importer.add(any())).thenReturn("res-wiki-1");

        StudyGuideService service = new StudyGuideService(graph, ai, importer);
        Map<String, Object> result = service.fetchAndImportMaterial("ann", "rest");

        verify(importer, times(1)).add(any());
        @SuppressWarnings("unchecked")
        Map<String, Object> fetchResult = (Map<String, Object>) result.get("fetchResult");
        assertEquals(true, fetchResult.get("added"));
        assertEquals("res-wiki-1", fetchResult.get("resourceId"));
    }
}

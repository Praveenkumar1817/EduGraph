package com.project.knowledgegraph.concept;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.project.knowledgegraph.concept.domain.Concept;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class ConceptJsonTest {

    /** Process -> Thread -> Operating System -> part of Process: such a circle once broke every page with a resource. */
    @Test
    void conceptsThatLinkBackToEachOtherCanBeSent() throws Exception {
        Concept process = new Concept("p", "Process", "", "OS", "", List.of());
        Concept thread = new Concept("t", "Thread", "", "OS", "", List.of());
        Concept os = new Concept("o", "Operating System", "", "OS", "", List.of());
        process.getPrerequisites().add(thread);
        thread.getPrerequisites().add(os);
        os.getPartOf().add(process);

        ObjectMapper mapper = new ObjectMapper();
        JsonNode json = mapper.readTree(mapper.writeValueAsString(process));

        JsonNode direct = json.get("prerequisites").get(0);
        assertEquals("Thread", direct.get("name").asText());
        assertFalse(direct.has("prerequisites"), "links of linked concepts are left out");
    }
}

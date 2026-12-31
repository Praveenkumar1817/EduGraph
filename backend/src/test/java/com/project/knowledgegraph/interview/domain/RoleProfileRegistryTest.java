package com.project.knowledgegraph.interview.domain;

import com.project.knowledgegraph.interview.domain.RoleProfile.DomainWeight;
import com.project.knowledgegraph.interview.domain.RoleProfile.Priority;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RoleProfileRegistryTest {

    private final RoleProfileRegistry registry = new RoleProfileRegistry();

    @Test
    void theWeightsOfEveryRoleAddUpAndOnlyMustHavesHaveAFloor() {
        assertEquals(List.of("backend-developer", "dsa-sde1", "devops-engineer", "data-engineer", "fullstack-engineer", "ai-ml-engineer"),
                registry.all().stream().map(RoleProfile::roleId).toList());
        for (RoleProfile role : registry.all()) {
            assertEquals(1.0, role.domainWeights().stream().mapToDouble(DomainWeight::weight).sum(), 1e-9, role.roleId());
            for (DomainWeight w : role.domainWeights()) {
                assertEquals(w.priority() == Priority.MUST_HAVE ? 0.60 : 0, w.minReadinessFloor(), role.roleId() + " " + w.domain());
            }
        }
        assertThrows(IllegalArgumentException.class, () -> registry.get("astronaut"));
        assertThrows(IllegalArgumentException.class, () -> registry.get(null));
    }

    /** The domains of the graph (seed.json) and names that uploaded material can bring. "-" matches nothing. */
    @ParameterizedTest
    @CsvSource({
            "OS, Operating Systems", "operating  systems, Operating Systems", "Operating System, Operating Systems",
            "CS3401 OS Lab, Operating Systems", "DBMS, DBMS", "Database, DBMS", "Networks, Computer Networks",
            "Computer Network, Computer Networks", "OOP, OOPS / Software Engineering", "OOPS, OOPS / Software Engineering",
            "Object-Oriented Programming, OOPS / Software Engineering", "Software Engineering, OOPS / Software Engineering",
            "DSA, DSA", "Data Structures & Algorithms, DSA", "Algorithms, DSA", "Data-Structures, DSA",
            "Neural Networks, -", "Philosophy, -", "Cosmology, -", "Genetic Algorithms, -", "General, -", "'', -"})
    void graphDomainsAreMatchedByWholeWords(String graphDomain, String expected) {
        List<String> matches = registry.get("backend-developer").domainWeights().stream()
                .filter(w -> w.covers(graphDomain)).map(DomainWeight::domain).toList();
        assertEquals(expected.equals("-") ? List.of() : List.of(expected), matches);
    }

    @Test
    void softwareEngineeringAloneDoesNotCoverOop() {
        DomainWeight engineering = registry.get("devops-engineer").domainWeights().get(3);
        assertEquals("Software Engineering", engineering.domain());
        assertFalse(engineering.covers("OOP"));
    }
}

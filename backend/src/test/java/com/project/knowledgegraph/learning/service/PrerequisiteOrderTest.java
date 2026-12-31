package com.project.knowledgegraph.learning.service;

import com.project.knowledgegraph.learning.service.PrerequisiteOrder.Edge;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PrerequisiteOrderTest {

    @Test
    void prerequisitesComeFirstAndTheRestInTheGivenOrder() {
        PrerequisiteOrder.Result result = PrerequisiteOrder.of(List.of("a", "b", "c", "d"),
                List.of(new Edge("d", "a", 0.9), new Edge("d", "b", 0.9), new Edge("x", "c", 0.9)), Comparator.naturalOrder());
        assertEquals(List.of("c", "d", "a", "b"), result.order());
        assertEquals(0, result.cyclesBroken());
        assertEquals(2, result.edges().size(), "a relation with an unknown concept is ignored");
    }

    @Test
    void aCycleIsBrokenAtItsLeastCertainRelation() {
        PrerequisiteOrder.Result result = PrerequisiteOrder.of(List.of("a", "b", "c"),
                List.of(new Edge("a", "b", 0.9), new Edge("b", "c", 0.5), new Edge("c", "a", 0.8)), Comparator.naturalOrder());
        assertEquals(List.of("c", "a", "b"), result.order());
        assertEquals(1, result.cyclesBroken());
        assertFalse(result.edges().contains(new Edge("b", "c", 0.5)));
    }
}

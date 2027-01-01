package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.common.ConflictException;
import com.project.knowledgegraph.common.ResourceNotFoundException;
import com.project.knowledgegraph.intelligence.domain.LearningGoal;
import com.project.knowledgegraph.intelligence.domain.LearningPlan;
import com.project.knowledgegraph.intelligence.domain.LearningPlanItem;
import com.project.knowledgegraph.intelligence.repository.LearningGoalRepository;
import com.project.knowledgegraph.intelligence.repository.LearningPlanItemRepository;
import com.project.knowledgegraph.intelligence.repository.LearningPlanRepository;
import com.project.knowledgegraph.testsupport.StubNeo4jClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class GoalAndPlanningEngineTest {

    private final LearningGoalRepository goalRepo = mock(LearningGoalRepository.class);
    private final LearningPlanRepository planRepo = mock(LearningPlanRepository.class);
    private final LearningPlanItemRepository itemRepo = mock(LearningPlanItemRepository.class);
    private final List<LearningPlanItem> items = new ArrayList<>();
    private final List<Map<String, Object>> graph = new ArrayList<>();
    private final GoalAndPlanningEngine engine =
            new GoalAndPlanningEngine(StubNeo4jClient.answering((cypher, params) -> graph), goalRepo, planRepo, itemRepo);

    @BeforeEach
    void storeInMemory() {
        when(goalRepo.save(any())).thenAnswer(c -> c.getArgument(0));
        when(planRepo.save(any())).thenAnswer(c -> c.getArgument(0));
        when(itemRepo.saveAll(any())).thenAnswer(c -> {
            Iterable<LearningPlanItem> saved = c.getArgument(0);
            saved.forEach(i -> { if (!items.contains(i)) items.add(i); });
            return items;
        });
        when(itemRepo.findByPlanIdOrderByOrderIndexAsc(anyString())).thenAnswer(c -> List.copyOf(items));
    }

    @Test
    void firstConceptLongerThanDailyBudgetStartsOnDayOneAsParts() {
        graph.add(concept("c1", "Database", 45, 0));
        graph.add(concept("c2", "SQL", 15, 1));

        LearningPlan plan = createPlan(7, 30);

        assertEquals(List.of("Database (Part 1/2)", "Database (Part 2/2)", "SQL"),
                items.stream().map(LearningPlanItem::getConceptName).toList());
        assertEquals(List.of(1, 2, 3), items.stream().map(LearningPlanItem::getScheduledDay).toList());
        assertEquals(List.of(30, 15, 15), items.stream().map(LearningPlanItem::getEstimatedMinutes).toList());
        assertEquals(List.of(1, 2, 3), items.stream().map(LearningPlanItem::getOrderIndex).toList());
        assertTrue(items.stream().allMatch(i -> "PENDING".equals(i.getStatus())));
        assertEquals(60, plan.getTotalEstimatedMinutes());
        assertFalse(plan.getRationale().contains("Over capacity"));
    }

    @Test
    void timeDeficitIsMarkedUnscheduledAndExplainedOnThePlan() {
        graph.add(concept("c1", "Database", 60, 0));
        graph.add(concept("c2", "SQL", 60, 1));
        graph.add(concept("c3", "JOIN", 60, 2));

        LearningPlan plan = createPlan(2, 60);

        assertEquals(List.of(1, 2, 0), items.stream().map(LearningPlanItem::getScheduledDay).toList());
        assertEquals(GoalAndPlanningEngine.UNSCHEDULED, items.get(2).getStatus());
        assertTrue(plan.getRationale().contains("180 min needed, 120 min available before the deadline, 60 min unscheduled"),
                plan.getRationale());
    }

    @Test
    void completingOnePartCompletesTheConceptButNoOther() {
        graph.add(concept("c1", "Database", 45, 0));
        graph.add(concept("c2", "SQL", 15, 1));
        createPlan(7, 30);
        when(itemRepo.findById(items.get(0).getId())).thenReturn(Optional.of(items.get(0)));

        engine.markPlanItemCompleted(items.get(0).getId());

        assertEquals(List.of("COMPLETED", "COMPLETED", "PENDING"), items.stream().map(LearningPlanItem::getStatus).toList());
    }

    @Test
    void replanSkipsConceptsCompletedInAnyEarlierVersion() {
        LearningGoal goal = goalWithPlans("APPROVED", "SUPERSEDED", "SUPERSEDED");
        // v1 completed c1, v2 completed c2, v3 (the latest) completed nothing.
        when(itemRepo.findByPlanIdOrderByOrderIndexAsc("v1")).thenReturn(List.of(planItem("c1", "COMPLETED"), planItem("c2", "PENDING")));
        when(itemRepo.findByPlanIdOrderByOrderIndexAsc("v2")).thenReturn(List.of(planItem("c2", "COMPLETED"), planItem("c3", "PENDING")));
        when(itemRepo.findByPlanIdOrderByOrderIndexAsc("v3")).thenReturn(List.of(planItem("c3", "IN_PROGRESS")));
        graph.add(concept("c1", "Database", 10, 0));
        graph.add(concept("c2", "SQL", 10, 1));
        graph.add(concept("c3", "JOIN", 10, 2));

        LearningPlan plan = (LearningPlan) engine.replanGoal(goal.getId(), "u1", null).get("plan");

        assertEquals(4, plan.getVersion());
        assertEquals("APPROVED", plan.getStatus());
        assertEquals(List.of("c3"), items.stream().map(LearningPlanItem::getConceptId).toList());
    }

    @Test
    void replanningDoesNotApproveAPlanTheStudentNeverApproved() {
        LearningGoal goal = goalWithPlans("DRAFT");
        assertEquals("DRAFT", ((LearningPlan) engine.replanGoal(goal.getId(), "u1", null).get("plan")).getStatus());
    }

    @Test
    void itemsOfAnUnapprovedPlanAreNotExecutable() {
        goalWithPlans("DRAFT");
        LearningPlanItem item = planItem("c1", "PENDING");
        item.setPlanId("v1");
        when(itemRepo.findById("i1")).thenReturn(Optional.of(item));
        assertThrows(ConflictException.class, () -> engine.requireExecutablePlanItem("i1", "u1"));
        assertThrows(ResourceNotFoundException.class, () -> engine.requireExecutablePlanItem("i1", "u2"));
    }

    @Test
    void goalStoresItsTargetConceptsAndRejectsUnknownOnes() {
        graph.add(concept("c1", "Database", 10, 0));
        LearningGoal goal = (LearningGoal) engine.createGoalAndPlan(
                "u1", "Exam", "", "ALL", null, 60, "HIGH", List.of("c1")).get("goal");
        assertEquals("c1", goal.getTargetConceptIdsCsv());

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> engine.createGoalAndPlan(
                "u1", "Exam", "", "ALL", null, 60, "HIGH", List.of("c1", "nope")));
        assertEquals("Unknown target concepts: nope", e.getMessage());
    }

    /** Plans v1, v2, ... with the given statuses. */
    @Test
    void emptyTargetConceptIdsCsvPassesEmptyListAndScopesByTargetIdsWhenPresent() {
        List<Map<String, Object>> captured = new ArrayList<>();
        GoalAndPlanningEngine scopedEngine = new GoalAndPlanningEngine(
                StubNeo4jClient.answering((cypher, params) -> {
                    if (cypher.contains("AS topoDepth")) {
                        captured.add(Map.copyOf(params));
                    }
                    return graph;
                }), goalRepo, planRepo, itemRepo);

        graph.add(concept("c1", "Array", 10, 0));
        scopedEngine.createGoalAndPlan("u1", "Exam", "", "DSA", LocalDate.now().plusDays(5), 30, "HIGH", List.of());
        assertEquals(List.of(), captured.get(0).get("targetIds"));

        scopedEngine.createGoalAndPlan("u1", "Targeted", "", "DSA", LocalDate.now().plusDays(5), 30, "HIGH", List.of("c1"));
        assertEquals(List.of("c1"), captured.get(1).get("targetIds"));
    }

    private LearningGoal goalWithPlans(String... statuses) {
        LearningGoal goal = new LearningGoal();
        goal.setUserId("u1");
        when(goalRepo.findByIdAndUserId(goal.getId(), "u1")).thenReturn(Optional.of(goal));
        List<LearningPlan> newestFirst = new ArrayList<>();
        for (int v = 1; v <= statuses.length; v++) {
            LearningPlan plan = new LearningPlan();
            plan.setId("v" + v);
            plan.setGoalId(goal.getId());
            plan.setVersion(v);
            plan.setStatus(statuses[v - 1]);
            newestFirst.add(0, plan);
            when(planRepo.findByIdAndUserId("v" + v, "u1")).thenReturn(Optional.of(plan));
        }
        when(planRepo.findByGoalIdOrderByVersionDesc(goal.getId())).thenReturn(newestFirst);
        return goal;
    }

    private static LearningPlanItem planItem(String conceptId, String status) {
        LearningPlanItem item = new LearningPlanItem();
        item.setConceptId(conceptId);
        item.setStatus(status);
        return item;
    }

    private LearningPlan createPlan(int days, int dailyMinutes) {
        Map<String, Object> view = engine.createGoalAndPlan(
                "u1", "Exam", "", "DBMS", LocalDate.now().plusDays(days), dailyMinutes, "HIGH", List.of());
        assertInstanceOf(LearningGoal.class, view.get("goal"));
        return (LearningPlan) view.get("plan");
    }

    private static Map<String, Object> concept(String id, String name, int minutes, int depth) {
        return Map.of("id", id, "name", name, "estimatedMinutes", minutes, "topoDepth", depth, "pMastery", 0.20, "stability", 1.0);
    }
}

package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.LearningPlan;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LearningPlanRepository extends JpaRepository<LearningPlan, String> {
    List<LearningPlan> findByGoalIdOrderByVersionDesc(String goalId);
    Optional<LearningPlan> findFirstByGoalIdOrderByVersionDesc(String goalId);
    Optional<LearningPlan> findByIdAndUserId(String id, String userId);
}

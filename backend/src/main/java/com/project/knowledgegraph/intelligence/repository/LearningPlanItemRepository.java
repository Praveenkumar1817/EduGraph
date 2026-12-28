package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.LearningPlanItem;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LearningPlanItemRepository extends JpaRepository<LearningPlanItem, String> {
    List<LearningPlanItem> findByPlanIdOrderByOrderIndexAsc(String planId);
}

package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.LearningDecision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface LearningDecisionRepository extends JpaRepository<LearningDecision, String> {
    List<LearningDecision> findByUserIdOrderByCreatedAtDesc(String userId);
}

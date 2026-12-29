package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.LearningWorkflow;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LearningWorkflowRepository extends JpaRepository<LearningWorkflow, String> {
    List<LearningWorkflow> findByUserIdOrderByUpdatedAtDesc(String userId);
    Optional<LearningWorkflow> findByUserIdAndIdempotencyKey(String userId, String idempotencyKey);
    Optional<LearningWorkflow> findByIdAndUserId(String id, String userId);
}

package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.InterventionOutcome;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface InterventionOutcomeRepository extends JpaRepository<InterventionOutcome, String> {
    List<InterventionOutcome> findByUserIdOrderByEvaluatedAtDesc(String userId);
    List<InterventionOutcome> findByInterventionId(String interventionId);
}

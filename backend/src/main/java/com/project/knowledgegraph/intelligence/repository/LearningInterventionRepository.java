package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LearningInterventionRepository extends JpaRepository<LearningIntervention, String> {
    List<LearningIntervention> findByUserIdOrderByCreatedAtDesc(String userId);
    List<LearningIntervention> findByUserIdAndConceptIdOrderByCreatedAtDesc(String userId, String conceptId);
    Optional<LearningIntervention> findByIdAndUserId(String id, String userId);
}

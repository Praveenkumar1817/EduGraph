package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.LearningIntervention;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface LearningInterventionRepository extends JpaRepository<LearningIntervention, String> {
    List<LearningIntervention> findByUserIdOrderByCreatedAtDesc(String userId);
    List<LearningIntervention> findByUserIdAndConceptIdOrderByCreatedAtDesc(String userId, String conceptId);
    Optional<LearningIntervention> findByIdAndUserId(String id, String userId);

    /** Returns 1 for the one submission that may be evaluated, 0 for every other, also when they arrive in parallel. */
    @Modifying
    @Query("UPDATE LearningIntervention i SET i.status = 'EVALUATED' WHERE i.id = :id AND i.status <> 'EVALUATED'")
    int claimForEvaluation(String id);
}

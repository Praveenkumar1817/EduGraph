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

    /**
     * Locks the row of an unfinished session until the end of the transaction. Returns 0 if it was completed already.
     * This is an update and not a locking read, because it has to see the committed row and not a cached entity. For
     * the same reason it clears the persistence context: what the request read before the evaluation can be outdated.
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE LearningIntervention i SET i.status = i.status WHERE i.id = :id AND i.status = 'EXECUTED'")
    int holdIfOpen(String id);
}

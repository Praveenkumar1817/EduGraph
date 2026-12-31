package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.FeynmanAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface FeynmanAttemptRepository extends JpaRepository<FeynmanAttempt, String> {
    java.util.List<FeynmanAttempt> findByUserIdAndCountedTrue(String userId);
    boolean existsBySessionIdAndCountedTrue(String sessionId);
    boolean existsByUserIdAndConceptIdAndExplanationHashAndCountedTrue(String userId, String conceptId, String explanationHash);

    /** Lets one transaction per student store an evaluation at a time, also across sessions. Released at its end. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended('feynman/' || :userId, 0)) AS text)", nativeQuery = true)
    String lockStudent(String userId);
}

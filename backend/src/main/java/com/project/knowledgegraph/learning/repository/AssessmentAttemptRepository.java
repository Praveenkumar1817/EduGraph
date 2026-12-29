package com.project.knowledgegraph.learning.repository;

import com.project.knowledgegraph.learning.domain.AssessmentAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

public interface AssessmentAttemptRepository extends JpaRepository<AssessmentAttempt, String> {

    /** Returns 1 for the one submission that may be graded, 0 for every other, also when they arrive in parallel. */
    @Transactional
    @Modifying
    @Query("UPDATE AssessmentAttempt a SET a.score = :score, a.gradedAt = :now WHERE a.id = :id AND a.gradedAt IS NULL")
    int claimForGrading(String id, double score, Instant now);

    /** Records an attempt that is graded on arrival. Returns 0 if the same one was recorded before. */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT INTO assessment_attempts (id, user_id, concept_id, score, created_at, graded_at)
            VALUES (:id, :userId, :conceptId, :score, now(), now())
            ON CONFLICT DO NOTHING
            """, nativeQuery = true)
    int insertGradedIfAbsent(String id, String userId, String conceptId, double score);
}

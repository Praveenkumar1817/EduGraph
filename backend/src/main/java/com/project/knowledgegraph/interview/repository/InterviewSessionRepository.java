package com.project.knowledgegraph.interview.repository;

import com.project.knowledgegraph.interview.domain.InterviewSession;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Updates clear the persistence context, so that the request does not go on with what it read before. */
public interface InterviewSessionRepository extends JpaRepository<InterviewSession, UUID> {

    List<InterviewSession> findTop50ByUserIdOrderByCreatedAtDesc(String userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InterviewSession s SET s.status = :status, s.updatedAt = :now WHERE s.id = :id")
    void setStatus(UUID id, InterviewSession.Status status, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InterviewSession s SET s.currentReadinessPct = :readinessPct, s.updatedAt = :now WHERE s.id = :id")
    void setReadiness(UUID id, Double readinessPct, Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InterviewSession s SET s.linkedGoalId = :goalId, s.updatedAt = :now WHERE s.id = :id")
    void setGoal(UUID id, String goalId, Instant now);

    /** Closes the sessions for a role that were started but never answered. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE InterviewSession s SET s.status = ABANDONED, s.updatedAt = :now
            WHERE s.userId = :userId AND s.roleId = :roleId AND s.status = ACTIVE
              AND NOT EXISTS (SELECT 1 FROM InterviewAttempt a WHERE a.sessionId = s.id)
            """)
    void abandonUnanswered(String userId, String roleId, Instant now);
}

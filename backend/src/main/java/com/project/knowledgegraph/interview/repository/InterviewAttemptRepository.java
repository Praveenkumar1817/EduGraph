package com.project.knowledgegraph.interview.repository;

import com.project.knowledgegraph.interview.domain.InterviewAttempt;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface InterviewAttemptRepository extends JpaRepository<InterviewAttempt, UUID> {

    List<InterviewAttempt> findBySessionIdOrderBySubmittedAtAsc(UUID sessionId);

    boolean existsByQuestionIdAndBktCountedTrue(UUID questionId);

    /** Whether the same text already counted for the concept, as the answer to another question. */
    @Query("""
            SELECT COUNT(a) > 0 FROM InterviewAttempt a JOIN InterviewQuestion q ON q.id = a.questionId
            WHERE a.userId = :userId AND q.conceptId = :conceptId AND a.studentAnswer = :answer AND a.bktCounted
            """)
    boolean alreadyCounted(String userId, String conceptId, String answer);

    /** Concept, difficulty, score and time of every answer that counted for the knowledge model. */
    @Query("""
            SELECT q.conceptId, q.difficulty, a.rubricScore, a.submittedAt FROM InterviewAttempt a JOIN InterviewQuestion q ON q.id = a.questionId
            WHERE a.userId = :userId AND a.bktCounted
            """)
    List<Object[]> findCounted(String userId);

    /** Pairs of session and question, one for each question with an attempt. */
    @Query("SELECT DISTINCT a.sessionId, a.questionId FROM InterviewAttempt a WHERE a.sessionId IN :sessionIds")
    List<Object[]> findAnswered(Collection<UUID> sessionIds);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE InterviewAttempt a SET a.readinessDelta = :delta WHERE a.id = :id")
    void setReadinessDelta(UUID id, Double delta);

    /** Lets one transaction per student store interview results at a time. Released at its end. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended('interview/' || :userId, 0)) AS text)", nativeQuery = true)
    String lockStudent(String userId);
}

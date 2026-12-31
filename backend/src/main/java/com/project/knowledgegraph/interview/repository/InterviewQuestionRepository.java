package com.project.knowledgegraph.interview.repository;

import com.project.knowledgegraph.interview.domain.InterviewQuestion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface InterviewQuestionRepository extends JpaRepository<InterviewQuestion, UUID> {
    List<InterviewQuestion> findBySessionIdOrderBySequenceOrderAsc(UUID sessionId);
    List<InterviewQuestion> findBySessionIdIn(Collection<UUID> sessionIds);
}

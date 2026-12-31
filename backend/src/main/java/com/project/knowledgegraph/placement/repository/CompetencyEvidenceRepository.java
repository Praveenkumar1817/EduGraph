package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.CompetencyEvidence;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CompetencyEvidenceRepository extends JpaRepository<CompetencyEvidence, UUID> {
    List<CompetencyEvidence> findByUserIdOrderByObservedAtAsc(String userId);
    List<CompetencyEvidence> findByUserIdAndCompetencyIdOrderByObservedAtDesc(String userId, String competencyId);
    boolean existsByUserIdAndTaskKeyAndThreadIdNot(String userId, String taskKey, UUID threadId);
    boolean existsByUserIdAndCompetencyIdAndAnswerHashAndThreadIdNot(String userId, String competencyId, String answerHash, UUID threadId);
}

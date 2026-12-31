package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.AdaptiveTurn;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface AdaptiveTurnRepository extends JpaRepository<AdaptiveTurn, UUID> {
    List<AdaptiveTurn> findByInterviewIdOrderByPositionAsc(UUID interviewId);
    List<AdaptiveTurn> findByInterviewIdInOrderByAskedAtAsc(Collection<UUID> interviewIds);
    List<AdaptiveTurn> findTop400ByUserIdOrderByAskedAtDesc(String userId);
}

package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.AdaptiveInterview;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AdaptiveInterviewRepository extends JpaRepository<AdaptiveInterview, UUID> {
    List<AdaptiveInterview> findByOpportunityIdOrderByStartedAtDesc(UUID opportunityId);
    List<AdaptiveInterview> findTop200ByUserIdOrderByStartedAtDesc(String userId);
    Optional<AdaptiveInterview> findFirstByOpportunityIdAndStatus(UUID opportunityId, AdaptiveInterview.Status status);
}

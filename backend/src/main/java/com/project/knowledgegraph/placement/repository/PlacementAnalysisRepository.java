package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.PlacementAnalysis;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PlacementAnalysisRepository extends JpaRepository<PlacementAnalysis, UUID> {
    Optional<PlacementAnalysis> findFirstByOpportunityIdOrderByVersionDesc(UUID opportunityId);
    List<PlacementAnalysis> findByOpportunityIdOrderByVersionDesc(UUID opportunityId);
}

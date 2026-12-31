package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.PlacementOpportunity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PlacementOpportunityRepository extends JpaRepository<PlacementOpportunity, UUID> {
    List<PlacementOpportunity> findTop50ByUserIdOrderByCreatedAtDesc(String userId);
}

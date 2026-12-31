package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.PlanRevision;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PlanRevisionRepository extends JpaRepository<PlanRevision, UUID> {
    List<PlanRevision> findTop20ByOpportunityIdOrderByCreatedAtDesc(UUID opportunityId);
}

package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.PreparationActivity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PreparationActivityRepository extends JpaRepository<PreparationActivity, UUID> {
    List<PreparationActivity> findByOpportunityIdOrderByPositionAscCreatedAtAsc(UUID opportunityId);
}

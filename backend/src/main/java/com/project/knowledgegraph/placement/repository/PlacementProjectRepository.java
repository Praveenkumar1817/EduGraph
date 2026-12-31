package com.project.knowledgegraph.placement.repository;

import com.project.knowledgegraph.placement.domain.PlacementProject;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PlacementProjectRepository extends JpaRepository<PlacementProject, UUID> {
    List<PlacementProject> findTop50ByUserIdOrderByCreatedAtDesc(String userId);
    long countByUserId(String userId);
}

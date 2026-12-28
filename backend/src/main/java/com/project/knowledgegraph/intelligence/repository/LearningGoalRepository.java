package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.LearningGoal;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface LearningGoalRepository extends JpaRepository<LearningGoal, String> {
    List<LearningGoal> findByUserIdOrderByCreatedAtDesc(String userId);
    Optional<LearningGoal> findByIdAndUserId(String id, String userId);
}

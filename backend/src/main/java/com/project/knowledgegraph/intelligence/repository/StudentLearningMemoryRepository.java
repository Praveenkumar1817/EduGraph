package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface StudentLearningMemoryRepository extends JpaRepository<StudentLearningMemory, String> {
    List<StudentLearningMemory> findByUserIdOrderByConfidenceDesc(String userId);
    Optional<StudentLearningMemory> findByUserIdAndMemoryKey(String userId, String memoryKey);
    List<StudentLearningMemory> findTop10ByUserIdAndConceptIdAndResolutionStatusOrderByLastValidatedAtDesc(
            String userId, String conceptId, String resolutionStatus);
    List<StudentLearningMemory> findByUserIdAndResolutionStatus(String userId, String resolutionStatus);
}

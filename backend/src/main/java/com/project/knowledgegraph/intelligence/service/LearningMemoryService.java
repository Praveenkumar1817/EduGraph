package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.repository.StudentLearningMemoryRepository;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

/**
 * Module H: Evidence-based Learning Memory.
 * Tracks misconceptions, effective strategies, and struggle patterns with confidence & evidence counts.
 */
@Service
public class LearningMemoryService {

    private final StudentLearningMemoryRepository memoryRepo;

    public LearningMemoryService(StudentLearningMemoryRepository memoryRepo) {
        this.memoryRepo = memoryRepo;
    }

    public StudentLearningMemory recordEvidence(
            String userId,
            String memoryKey,
            String memoryType,
            String conceptId,
            String summary,
            boolean positiveSignal) {
        StudentLearningMemory mem = memoryRepo.findByUserIdAndMemoryKey(userId, memoryKey)
                .orElseGet(() -> {
                    StudentLearningMemory m = new StudentLearningMemory();
                    m.setUserId(userId);
                    m.setMemoryKey(memoryKey);
                    m.setMemoryType(memoryType);
                    m.setConceptId(conceptId);
                    m.setSummary(summary);
                    m.setConfidence(0.45);
                    m.setEvidenceCount(0);
                    return m;
                });

        mem.setSummary(summary);
        mem.setEvidenceCount(mem.getEvidenceCount() + 1);
        double delta = positiveSignal ? 0.12 : -0.10;
        mem.setConfidence(Math.max(0.10, Math.min(0.98, mem.getConfidence() + delta)));
        mem.setLastValidatedAt(Instant.now());
        return memoryRepo.save(mem);
    }

    public List<StudentLearningMemory> getMemories(String userId) {
        return memoryRepo.findByUserIdOrderByConfidenceDesc(userId);
    }
}

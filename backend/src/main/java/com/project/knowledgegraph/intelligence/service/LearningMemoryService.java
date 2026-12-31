package com.project.knowledgegraph.intelligence.service;

import com.project.knowledgegraph.intelligence.domain.StudentLearningMemory;
import com.project.knowledgegraph.intelligence.repository.StudentLearningMemoryRepository;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Module H: Evidence-based Learning Memory.
 * Tracks misconceptions, effective strategies, and struggle patterns with confidence & evidence counts.
 */
@Service
public class LearningMemoryService {

    public static final String MISCONCEPTION = "MISCONCEPTION";
    static final String OPEN = "OPEN";
    static final String RESOLVED = "RESOLVED";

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

    /**
     * Records a claim that contradicts the material. The same misconception stays one memory that gains evidence, and
     * one that was resolved is opened again.
     *
     * @param knownId the open misconception that the claim repeats in other words, or null
     */
    public StudentLearningMemory recordMisconception(
            String userId, String conceptId, String knownId, String claim, String summary, String evidenceQuote, String sourceChunkId) {
        String normalized = claim.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        String key = Optional.ofNullable(knownId).flatMap(memoryRepo::findById)
                .filter(m -> userId.equals(m.getUserId()) && MISCONCEPTION.equals(m.getMemoryType()))
                .map(StudentLearningMemory::getMemoryKey)
                .orElseGet(() -> MISCONCEPTION + ":" + conceptId + ":"
                        + UUID.nameUUIDFromBytes(normalized.getBytes(StandardCharsets.UTF_8)));

        StudentLearningMemory mem = recordEvidence(userId, key, MISCONCEPTION, conceptId, summary, true);
        mem.setClaim(claim);
        mem.setEvidenceQuote(evidenceQuote);
        mem.setSourceChunkId(sourceChunkId);
        mem.setResolutionStatus(OPEN);
        mem.setResolvedAt(null);
        return memoryRepo.save(mem);
    }

    public List<StudentLearningMemory> getOpenMisconceptions(String userId, String conceptId) {
        return memoryRepo.findTop10ByUserIdAndConceptIdAndResolutionStatusOrderByLastValidatedAtDesc(userId, conceptId, OPEN);
    }

    /** How many open misconceptions the student has, by concept id. */
    public Map<String, Integer> countOpenMisconceptions(String userId) {
        Map<String, Integer> counts = new HashMap<>();
        for (StudentLearningMemory m : memoryRepo.findByUserIdAndResolutionStatus(userId, OPEN)) {
            if (m.getConceptId() != null) counts.merge(m.getConceptId(), 1, Integer::sum);
        }
        return counts;
    }

    /** Closes those of the given misconceptions that are open, and returns them. */
    public List<StudentLearningMemory> resolveMisconceptions(String userId, String conceptId, Collection<String> ids) {
        if (ids.isEmpty()) return List.of();
        return getOpenMisconceptions(userId, conceptId).stream().filter(m -> ids.contains(m.getId())).map(m -> {
            m.setResolutionStatus(RESOLVED);
            m.setResolvedAt(Instant.now());
            return memoryRepo.save(m);
        }).toList();
    }

    public List<StudentLearningMemory> getMemories(String userId) {
        return memoryRepo.findByUserIdOrderByConfidenceDesc(userId);
    }
}

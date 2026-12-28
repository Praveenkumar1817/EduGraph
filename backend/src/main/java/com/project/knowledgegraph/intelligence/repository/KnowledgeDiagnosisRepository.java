package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.KnowledgeDiagnosis;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface KnowledgeDiagnosisRepository extends JpaRepository<KnowledgeDiagnosis, String> {
    List<KnowledgeDiagnosis> findByUserIdOrderByDiagnosedAtDesc(String userId);
}

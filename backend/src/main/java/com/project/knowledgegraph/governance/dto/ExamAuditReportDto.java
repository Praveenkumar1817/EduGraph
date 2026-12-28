package com.project.knowledgegraph.governance.dto;

import java.util.List;
import java.util.Map;

/**
 * Typed OBE Question Paper Audit Report DTO.
 */
public record ExamAuditReportDto(
        AuditSummary summary,
        List<QuestionAuditItem> questions
) {
    public record AuditSummary(
            String examFileName,
            int totalQuestions,
            int totalMarks,
            int inSyllabusCount,
            int outOfSyllabusCount,
            long syllabusAlignmentPct,
            int hotPct,
            int targetHotPct,
            List<String> missingCos,
            String blueprintStatus,
            List<String> blueprintWarnings,
            Map<String, Integer> bloomDistribution,
            Map<String, Integer> unitMarks,
            Map<String, Integer> coMarks
    ) {}

    public record QuestionAuditItem(
            int questionNumber,
            String question,
            int marks,
            String bloomLevel,
            String status,
            String matchedUnit,
            Integer unitNumber,
            String coCode,
            double unitSimilarity,
            List<Map<String, Object>> citations
    ) {}
}

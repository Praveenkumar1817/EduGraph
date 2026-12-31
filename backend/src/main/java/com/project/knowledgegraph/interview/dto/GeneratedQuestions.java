package com.project.knowledgegraph.interview.dto;

import com.project.knowledgegraph.intelligence.dto.FeynmanEvaluation.Evidence;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.Difficulty;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.GenerationMode;
import com.project.knowledgegraph.interview.domain.InterviewQuestion.Type;

import java.util.List;

/** The questions that the AI service wrote about one concept. */
public record GeneratedQuestions(List<Question> questions) {

    public record Question(
            Difficulty difficulty,
            Type questionType,
            String prompt,
            List<String> expectedKeyPoints,
            List<Evidence> citations,
            GenerationMode generationMode) {}
}

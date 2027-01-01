package com.project.knowledgegraph.concept.controller;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.project.knowledgegraph.concept.domain.Concept;
import com.project.knowledgegraph.learning.dto.ConceptLearningState;

/** A concept with all its fields, and next to them the caller's learning state of it. */
public record ConceptGraphNode(
        @JsonUnwrapped Concept concept,
        @JsonUnwrapped ConceptLearningState state,
        boolean hasMaterial) {}

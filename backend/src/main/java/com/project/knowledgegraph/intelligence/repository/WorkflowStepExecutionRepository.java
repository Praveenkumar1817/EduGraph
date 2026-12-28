package com.project.knowledgegraph.intelligence.repository;

import com.project.knowledgegraph.intelligence.domain.WorkflowStepExecution;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface WorkflowStepExecutionRepository extends JpaRepository<WorkflowStepExecution, String> {
    List<WorkflowStepExecution> findByWorkflowIdOrderByStartedAtAsc(String workflowId);
}

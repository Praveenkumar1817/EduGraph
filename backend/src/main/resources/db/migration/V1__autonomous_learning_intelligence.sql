-- EduGraph Autonomous Learning Intelligence PostgreSQL Schema (Reference DDL)
-- Matches JPA @Entity definitions in com.project.knowledgegraph.intelligence.domain

CREATE TABLE IF NOT EXISTS app_users (
    id VARCHAR(64) PRIMARY KEY,
    username VARCHAR(100) NOT NULL UNIQUE,
    display_name VARCHAR(150) NOT NULL,
    role VARCHAR(32) NOT NULL DEFAULT 'STUDENT',
    daily_study_minutes INT NOT NULL DEFAULT 60,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS learning_goals (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    title VARCHAR(250) NOT NULL,
    description TEXT,
    target_domain VARCHAR(120),
    target_concept_ids_csv TEXT,
    target_date DATE,
    daily_study_minutes INT NOT NULL DEFAULT 60,
    priority VARCHAR(24) NOT NULL DEFAULT 'HIGH',
    status VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    progress_pct INT NOT NULL DEFAULT 0,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_learning_goals_user ON learning_goals(user_id, status);

CREATE TABLE IF NOT EXISTS learning_plans (
    id VARCHAR(64) PRIMARY KEY,
    goal_id VARCHAR(64) NOT NULL REFERENCES learning_goals(id) ON DELETE CASCADE,
    user_id VARCHAR(64) NOT NULL,
    version INT NOT NULL DEFAULT 1,
    status VARCHAR(32) NOT NULL DEFAULT 'DRAFT',
    total_estimated_minutes INT NOT NULL DEFAULT 0,
    rationale TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_learning_plans_goal ON learning_plans(goal_id);
CREATE INDEX IF NOT EXISTS idx_learning_plans_user ON learning_plans(user_id, status);

CREATE TABLE IF NOT EXISTS learning_plan_items (
    id VARCHAR(64) PRIMARY KEY,
    plan_id VARCHAR(64) NOT NULL REFERENCES learning_plans(id) ON DELETE CASCADE,
    concept_id VARCHAR(64) NOT NULL,
    concept_name VARCHAR(200) NOT NULL,
    order_index INT NOT NULL,
    scheduled_day INT NOT NULL DEFAULT 1,
    action_type VARCHAR(48) NOT NULL,
    estimated_minutes INT NOT NULL DEFAULT 15,
    status VARCHAR(32) NOT NULL DEFAULT 'PENDING',
    rationale TEXT,
    completed_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_plan_items_plan ON learning_plan_items(plan_id, order_index);

CREATE TABLE IF NOT EXISTS learning_workflows (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    goal_id VARCHAR(64) NOT NULL,
    plan_id VARCHAR(64),
    current_state VARCHAR(40) NOT NULL DEFAULT 'CREATED',
    idempotency_key VARCHAR(128),
    retry_count INT NOT NULL DEFAULT 0,
    last_error TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_workflows_user ON learning_workflows(user_id, current_state);
CREATE UNIQUE INDEX IF NOT EXISTS idx_workflows_user_idemp ON learning_workflows(user_id, idempotency_key);

CREATE TABLE IF NOT EXISTS workflow_step_executions (
    id VARCHAR(64) PRIMARY KEY,
    workflow_id VARCHAR(64) NOT NULL REFERENCES learning_workflows(id) ON DELETE CASCADE,
    step_name VARCHAR(80) NOT NULL,
    status VARCHAR(24) NOT NULL,
    attempt_number INT NOT NULL DEFAULT 1,
    details TEXT,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    finished_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_wf_steps_workflow ON workflow_step_executions(workflow_id, started_at);

CREATE TABLE IF NOT EXISTS learning_interventions (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    workflow_id VARCHAR(64),
    plan_item_id VARCHAR(64),
    concept_id VARCHAR(64) NOT NULL,
    concept_name VARCHAR(200) NOT NULL,
    intervention_type VARCHAR(48) NOT NULL,
    objective TEXT NOT NULL,
    strategy_reason TEXT,
    content_summary TEXT,
    citations_json TEXT,
    answer_key_json TEXT,
    baseline_mastery DOUBLE PRECISION NOT NULL DEFAULT 0.20,
    baseline_retrievability DOUBLE PRECISION NOT NULL DEFAULT 1.0,
    status VARCHAR(24) NOT NULL DEFAULT 'EXECUTED',
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    executed_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_interventions_user ON learning_interventions(user_id, status);

CREATE TABLE IF NOT EXISTS intervention_outcomes (
    id VARCHAR(64) PRIMARY KEY,
    intervention_id VARCHAR(64) NOT NULL REFERENCES learning_interventions(id) ON DELETE CASCADE,
    user_id VARCHAR(64) NOT NULL,
    concept_id VARCHAR(64) NOT NULL,
    post_mastery DOUBLE PRECISION NOT NULL,
    post_retrievability DOUBLE PRECISION NOT NULL,
    assessment_score DOUBLE PRECISION NOT NULL,
    mastery_delta DOUBLE PRECISION NOT NULL,
    outcome_status VARCHAR(32) NOT NULL,
    evaluation_summary TEXT,
    next_action_recommended VARCHAR(64),
    evaluated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_outcomes_user ON intervention_outcomes(user_id, evaluated_at);

CREATE TABLE IF NOT EXISTS assessment_attempts (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    concept_id VARCHAR(64) NOT NULL,
    answer_key_json TEXT,
    score DOUBLE PRECISION,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    graded_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_attempts_user ON assessment_attempts(user_id, concept_id);

CREATE TABLE IF NOT EXISTS knowledge_diagnoses (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    concept_id VARCHAR(64) NOT NULL,
    concept_name VARCHAR(200) NOT NULL,
    severity VARCHAR(24) NOT NULL,
    diagnosis_message TEXT NOT NULL,
    root_causes_summary TEXT,
    confidence DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    evidence_count INT NOT NULL DEFAULT 0,
    diagnosed_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE TABLE IF NOT EXISTS student_learning_memory (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    memory_key VARCHAR(160) NOT NULL,
    memory_type VARCHAR(40) NOT NULL,
    concept_id VARCHAR(64),
    summary TEXT NOT NULL,
    confidence DOUBLE PRECISION NOT NULL DEFAULT 0.5,
    evidence_count INT NOT NULL DEFAULT 1,
    last_validated_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_memory_user_key ON student_learning_memory(user_id, memory_key);

CREATE TABLE IF NOT EXISTS learning_decisions (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    concept_id VARCHAR(64) NOT NULL,
    concept_name VARCHAR(200) NOT NULL,
    selected_action VARCHAR(48) NOT NULL,
    expected_value_score DOUBLE PRECISION NOT NULL,
    why_this_action TEXT NOT NULL,
    why_now TEXT NOT NULL,
    supporting_evidence TEXT,
    expected_benefit TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);

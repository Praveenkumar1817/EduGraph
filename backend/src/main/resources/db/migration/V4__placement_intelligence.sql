-- Placement intelligence: jobs, the analysis of their descriptions, adaptive interviews, evidence and plans.
-- Reference DDL like V1 to V3: Hibernate (ddl-auto: update) creates these on startup.
-- Matches the JPA @Entity definitions in com.project.knowledgegraph.placement.domain
-- Deleting a job deletes everything that belongs to it.

CREATE TABLE IF NOT EXISTS placement_opportunities (
    id UUID PRIMARY KEY,
    version BIGINT,
    user_id VARCHAR(64) NOT NULL,
    company VARCHAR(120),
    title VARCHAR(200) NOT NULL,
    job_description TEXT NOT NULL,
    job_url VARCHAR(2000),
    interview_date DATE,
    daily_minutes INT NOT NULL,
    preferred_modes_json JSONB NOT NULL,
    extra_context TEXT,
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    -- learning_goals(id). Not a foreign key: a goal can be deleted without its job.
    linked_goal_id VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_placement_opportunities_user ON placement_opportunities(user_id, created_at);

-- Every version is kept; the latest one is used. source_hash tells whether the description changed since.
CREATE TABLE IF NOT EXISTS placement_jd_analyses (
    id UUID PRIMARY KEY,
    opportunity_id UUID NOT NULL REFERENCES placement_opportunities(id) ON DELETE CASCADE,
    version INT NOT NULL,
    source_hash VARCHAR(64) NOT NULL,
    -- JobAnalysis: requirements with the sentence they come from, and competencies with their concepts
    result_json JSONB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_placement_analysis_version UNIQUE (opportunity_id, version)
);

CREATE TABLE IF NOT EXISTS placement_projects (
    id UUID PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    name VARCHAR(200) NOT NULL,
    summary TEXT NOT NULL,
    -- NULL if the student did not say it. It is never filled in for them.
    contribution TEXT,
    technologies_json JSONB NOT NULL,
    documentation TEXT,
    document_name VARCHAR(255),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_placement_projects_user ON placement_projects(user_id, created_at);

CREATE TABLE IF NOT EXISTS adaptive_interviews (
    id UUID PRIMARY KEY,
    version BIGINT,
    user_id VARCHAR(64) NOT NULL,
    opportunity_id UUID NOT NULL REFERENCES placement_opportunities(id) ON DELETE CASCADE,
    mode VARCHAR(24) NOT NULL CHECK (mode IN ('FUNDAMENTALS', 'DSA', 'DEBUGGING', 'SYSTEM_DESIGN', 'PROJECT', 'BEHAVIOURAL')),
    competency_ids_json JSONB NOT NULL,
    -- placement_projects(id). Not a foreign key: the interview stays when the project is deleted.
    project_id UUID,
    target_level VARCHAR(16) NOT NULL CHECK (target_level IN ('FOUNDATIONAL', 'INTERMEDIATE', 'ADVANCED', 'EXPERT')),
    minutes INT NOT NULL,
    max_turns INT NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'COMPLETED', 'ABANDONED')),
    end_reason TEXT,
    started_at TIMESTAMP WITH TIME ZONE NOT NULL,
    ended_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_adaptive_interviews_user ON adaptive_interviews(user_id, started_at);
CREATE INDEX IF NOT EXISTS idx_adaptive_interviews_opportunity ON adaptive_interviews(opportunity_id, started_at);

-- One question with its answer. A question and its follow-ups form a thread; thread_id is the id of the first turn.
CREATE TABLE IF NOT EXISTS adaptive_turns (
    id UUID PRIMARY KEY,
    interview_id UUID NOT NULL REFERENCES adaptive_interviews(id) ON DELETE CASCADE,
    user_id VARCHAR(64) NOT NULL,
    position INT NOT NULL,
    thread_id UUID NOT NULL,
    task_json JSONB NOT NULL,
    prompt TEXT NOT NULL,
    follow_up_action VARCHAR(24) CHECK (follow_up_action IN ('PROBE', 'CLARIFY', 'COUNTEREXAMPLE')),
    follow_up_type VARCHAR(32),
    criterion_id VARCHAR(64),
    reason TEXT NOT NULL,
    revisit BOOLEAN NOT NULL,
    asked_at TIMESTAMP WITH TIME ZONE NOT NULL,
    answer TEXT,
    code TEXT,
    code_language VARCHAR(16),
    answered_at TIMESTAMP WITH TIME ZONE,
    evaluation_json JSONB,
    -- Set on the first turn once the thread was turned into evidence, so that this happens only once.
    closing_note TEXT,
    CONSTRAINT uq_adaptive_turn_position UNIQUE (interview_id, position)
);
CREATE INDEX IF NOT EXISTS idx_adaptive_turns_user ON adaptive_turns(user_id, asked_at);

-- What one thread showed about one ability. Estimates and readiness are computed from these rows and stored nowhere.
CREATE TABLE IF NOT EXISTS competency_evidence (
    id UUID PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    interview_id UUID NOT NULL,
    thread_id UUID NOT NULL REFERENCES adaptive_turns(id) ON DELETE CASCADE,
    competency_id VARCHAR(64) NOT NULL,
    dimension VARCHAR(32) NOT NULL CHECK (dimension IN ('CONCEPTUAL_UNDERSTANDING', 'TECHNICAL_EXPLANATION', 'PRACTICAL_APPLICATION',
        'PROBLEM_SOLVING', 'DEBUGGING', 'COMPLEXITY_ANALYSIS', 'TRADE_OFF_REASONING', 'COMMUNICATION', 'TIME_CONSTRAINED_PERFORMANCE')),
    level VARCHAR(16) NOT NULL CHECK (level IN ('FOUNDATIONAL', 'INTERMEDIATE', 'ADVANCED', 'EXPERT')),
    mode VARCHAR(24) NOT NULL CHECK (mode IN ('FUNDAMENTALS', 'DSA', 'DEBUGGING', 'SYSTEM_DESIGN', 'PROJECT', 'BEHAVIOURAL')),
    score DOUBLE PRECISION NOT NULL,
    certainty DOUBLE PRECISION NOT NULL,
    -- FALSE for repetitions and copied answers: they are shown, but do not count.
    independent BOOLEAN NOT NULL,
    note TEXT NOT NULL,
    task_key VARCHAR(200) NOT NULL,
    answer_hash VARCHAR(64) NOT NULL,
    observed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_competency_evidence_thread UNIQUE (thread_id, competency_id, dimension)
);
CREATE INDEX IF NOT EXISTS idx_competency_evidence_user ON competency_evidence(user_id, competency_id, observed_at);

CREATE TABLE IF NOT EXISTS preparation_activities (
    id UUID PRIMARY KEY,
    opportunity_id UUID NOT NULL REFERENCES placement_opportunities(id) ON DELETE CASCADE,
    -- The same key in a new plan is the same activity, which therefore stays.
    activity_key VARCHAR(300) NOT NULL,
    type VARCHAR(32) NOT NULL CHECK (type IN ('STUDY_CONCEPT', 'REVISE_CONCEPT', 'FEYNMAN_EXPLANATION', 'REVISIT_MISCONCEPTION', 'ADD_MATERIAL',
        'CODING_PROBLEM', 'DEBUGGING', 'INTERVIEW_QUESTION', 'SYSTEM_DESIGN', 'MOCK_INTERVIEW')),
    title VARCHAR(300) NOT NULL,
    competency_id VARCHAR(64),
    competency_name VARCHAR(200),
    dimension VARCHAR(32) CHECK (dimension IN ('CONCEPTUAL_UNDERSTANDING', 'TECHNICAL_EXPLANATION', 'PRACTICAL_APPLICATION',
        'PROBLEM_SOLVING', 'DEBUGGING', 'COMPLEXITY_ANALYSIS', 'TRADE_OFF_REASONING', 'COMMUNICATION', 'TIME_CONSTRAINED_PERFORMANCE')),
    mode VARCHAR(24) CHECK (mode IN ('FUNDAMENTALS', 'DSA', 'DEBUGGING', 'SYSTEM_DESIGN', 'PROJECT', 'BEHAVIOURAL')),
    concept_id VARCHAR(64),
    concept_name VARCHAR(250),
    importance VARCHAR(16) NOT NULL CHECK (importance IN ('CRITICAL', 'IMPORTANT', 'SUPPORTING', 'OPTIONAL')),
    reason TEXT NOT NULL,
    evidence TEXT NOT NULL,
    prerequisite TEXT,
    demonstrates TEXT NOT NULL,
    minutes INT NOT NULL,
    scheduled_for DATE,
    position INT NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('PLANNED', 'COMPLETED', 'SUPERSEDED')),
    status_reason TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    closed_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX IF NOT EXISTS idx_preparation_activities_opportunity ON preparation_activities(opportunity_id, status, position);

CREATE TABLE IF NOT EXISTS preparation_plan_revisions (
    id UUID PRIMARY KEY,
    opportunity_id UUID NOT NULL REFERENCES placement_opportunities(id) ON DELETE CASCADE,
    reason TEXT NOT NULL,
    changes_json JSONB NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_preparation_revisions_opportunity ON preparation_plan_revisions(opportunity_id, created_at);

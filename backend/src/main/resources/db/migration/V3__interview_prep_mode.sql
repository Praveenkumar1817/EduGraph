-- Interview prep: mock interview sessions, their questions, and every graded answer.
-- Reference DDL like V1 and V2: Hibernate (ddl-auto: update) creates these on startup.
-- Matches the JPA @Entity definitions in com.project.knowledgegraph.interview.domain

CREATE TABLE IF NOT EXISTS interview_sessions (
    id UUID PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    role_id VARCHAR(64) NOT NULL,
    target_company VARCHAR(120),
    -- Names of the concepts the student chose, for display. NULL: the weakest prerequisites come first.
    focus_area TEXT,
    focus_concept_ids_json JSONB NOT NULL,
    question_count INT NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'COMPLETED', 'ABANDONED')),
    -- NULL as long as no domain of the role has concepts with material or answers.
    initial_readiness_pct DOUBLE PRECISION,
    current_readiness_pct DOUBLE PRECISION,
    -- learning_goals(id). Not a foreign key: a goal can be deleted without its interview.
    linked_goal_id VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_interview_sessions_user ON interview_sessions(user_id, created_at);

CREATE TABLE IF NOT EXISTS interview_questions (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES interview_sessions(id) ON DELETE CASCADE,
    concept_id VARCHAR(64) NOT NULL,
    concept_name VARCHAR(250) NOT NULL,
    domain VARCHAR(120) NOT NULL,
    difficulty VARCHAR(16) NOT NULL CHECK (difficulty IN ('BASIC', 'INTERMEDIATE', 'PRACTICAL')),
    question_type VARCHAR(16) NOT NULL CHECK (question_type IN ('CONCEPTUAL', 'SCENARIO', 'CODING')),
    prompt_text TEXT NOT NULL,
    expected_key_points_json JSONB NOT NULL,
    -- [{chunkId, resourceId, resourceTitle, pageNumber, sentenceIndex, quote}]
    source_citations_json JSONB NOT NULL,
    generation_mode VARCHAR(24) NOT NULL CHECK (generation_mode IN ('OLLAMA', 'DETERMINISTIC_FALLBACK')),
    sequence_order INT NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_interview_questions_session ON interview_questions(session_id, sequence_order);

-- The id is derived from the question and the text, so sending an answer twice stores and counts it once.
-- A question can have many attempts, of which one at most has bkt_counted = true.
CREATE TABLE IF NOT EXISTS interview_attempts (
    id UUID PRIMARY KEY,
    question_id UUID NOT NULL REFERENCES interview_questions(id) ON DELETE CASCADE,
    session_id UUID NOT NULL REFERENCES interview_sessions(id) ON DELETE CASCADE,
    user_id VARCHAR(64) NOT NULL,
    student_answer TEXT NOT NULL,
    rubric_score INT NOT NULL,
    rubric_band VARCHAR(24) NOT NULL
        CHECK (rubric_band IN ('STRONG', 'DEVELOPING', 'NEEDS_IMPROVEMENT', 'MISCONCEPTION')),
    points_covered_count INT NOT NULL,
    points_total_count INT NOT NULL,
    support_ratio DOUBLE PRECISION NOT NULL,
    contradiction_count INT NOT NULL,
    evaluation_json JSONB NOT NULL,
    bkt_counted BOOLEAN NOT NULL,
    bkt_reason TEXT NOT NULL,
    mastery_before DOUBLE PRECISION,
    mastery_after DOUBLE PRECISION,
    -- Change of the session's readiness, in percentage points. NULL if the answer did not count.
    readiness_delta DOUBLE PRECISION,
    submitted_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_interview_attempts_question ON interview_attempts(question_id, submitted_at);
CREATE INDEX IF NOT EXISTS idx_interview_attempts_session ON interview_attempts(session_id, submitted_at);

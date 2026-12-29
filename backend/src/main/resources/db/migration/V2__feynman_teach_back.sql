-- Feynman teach-back: evaluated explanations, and misconceptions in the learning memory.
-- Reference DDL like V1: Hibernate (ddl-auto: update) creates these on startup.

CREATE TABLE IF NOT EXISTS feynman_evaluations (
    id VARCHAR(64) PRIMARY KEY,
    user_id VARCHAR(64) NOT NULL,
    session_id VARCHAR(64) NOT NULL,
    concept_id VARCHAR(64) NOT NULL,
    explanation TEXT NOT NULL,
    explanation_hash VARCHAR(64) NOT NULL,
    coverage_score INT NOT NULL,
    counted BOOLEAN NOT NULL,
    evidence_score DOUBLE PRECISION,
    result_json TEXT,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_feynman_session ON feynman_evaluations(session_id);
CREATE INDEX IF NOT EXISTS idx_feynman_text ON feynman_evaluations(user_id, concept_id, explanation_hash);

ALTER TABLE student_learning_memory ADD COLUMN IF NOT EXISTS claim TEXT;
ALTER TABLE student_learning_memory ADD COLUMN IF NOT EXISTS evidence_quote TEXT;
ALTER TABLE student_learning_memory ADD COLUMN IF NOT EXISTS source_chunk_id VARCHAR(64);
ALTER TABLE student_learning_memory ADD COLUMN IF NOT EXISTS resolution_status VARCHAR(16);
ALTER TABLE student_learning_memory ADD COLUMN IF NOT EXISTS resolved_at TIMESTAMP WITH TIME ZONE;

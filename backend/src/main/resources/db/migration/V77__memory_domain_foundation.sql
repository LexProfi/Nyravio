-- Memory domain foundation: provenance, versioning, mutation integrity
-- Adds structural provenance fields and optimistic version counter to user_facts.

ALTER TABLE user_facts ADD COLUMN version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE user_facts ADD COLUMN origin_author VARCHAR(16) NOT NULL DEFAULT 'unknown';
ALTER TABLE user_facts ADD COLUMN extraction_method VARCHAR(32) NOT NULL DEFAULT 'unknown';
ALTER TABLE user_facts ADD COLUMN last_modified_by VARCHAR(16) NOT NULL DEFAULT 'user';
ALTER TABLE user_facts ADD COLUMN forgotten_by VARCHAR(16);
ALTER TABLE user_facts ADD COLUMN source_conversation_id VARCHAR(255);
ALTER TABLE user_facts ADD COLUMN source_message_id VARCHAR(255);
ALTER TABLE user_facts ADD COLUMN source_message_revision INTEGER;

CREATE INDEX idx_user_facts_content_dedup
    ON user_facts (tenant_id, user_id, forgotten);

CREATE INDEX idx_user_facts_project_access
    ON user_facts (tenant_id, user_id, project_id, forgotten);

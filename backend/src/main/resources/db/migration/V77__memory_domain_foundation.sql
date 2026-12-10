-- Memory domain foundation: provenance, versioning, mutation integrity
-- Adds structural provenance fields and optimistic version counter to user_facts.

ALTER TABLE user_facts ADD COLUMN version INTEGER NOT NULL DEFAULT 1;
ALTER TABLE user_facts ADD COLUMN origin_author VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN';
ALTER TABLE user_facts ADD COLUMN extraction_method VARCHAR(32) NOT NULL DEFAULT 'UNKNOWN';
ALTER TABLE user_facts ADD COLUMN last_modified_by VARCHAR(16) NOT NULL DEFAULT 'USER';
ALTER TABLE user_facts ADD COLUMN forgotten_by VARCHAR(16);
ALTER TABLE user_facts ADD COLUMN source_conversation_id VARCHAR(255);
ALTER TABLE user_facts ADD COLUMN source_message_id VARCHAR(255);
ALTER TABLE user_facts ADD COLUMN source_message_revision INTEGER;

-- Backfill provenance from legacy source column for existing facts.
UPDATE user_facts SET origin_author = 'ASSISTANT', extraction_method = 'TOOL_EXTRACTION'
    WHERE source = 'ai';
UPDATE user_facts SET origin_author = 'USER', extraction_method = 'USER_DIRECT'
    WHERE source = 'manual';
UPDATE user_facts SET origin_author = 'USER', extraction_method = 'CORRECTION'
    WHERE source = 'user_corrected';

-- Backfill source_conversation_id from conversation_id for tool-extracted facts.
UPDATE user_facts SET source_conversation_id = conversation_id
    WHERE extraction_method = 'TOOL_EXTRACTION' AND conversation_id IS NOT NULL;

CREATE INDEX idx_user_facts_content_dedup
    ON user_facts (tenant_id, user_id, forgotten);

CREATE INDEX idx_user_facts_project_access
    ON user_facts (tenant_id, user_id, project_id, forgotten);

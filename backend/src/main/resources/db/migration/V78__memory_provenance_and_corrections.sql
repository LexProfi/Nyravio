-- =================================================================
-- V78: Add provenance columns to user_facts, version tracking
--      to fact_corrections.
-- =================================================================

-- user_facts: provenance columns
ALTER TABLE user_facts ADD COLUMN origin_author VARCHAR(32) NOT NULL DEFAULT 'unknown';
ALTER TABLE user_facts ADD COLUMN extraction_method VARCHAR(32) NOT NULL DEFAULT 'unknown';
ALTER TABLE user_facts ADD COLUMN last_modified_by VARCHAR(32);
ALTER TABLE user_facts ADD COLUMN extraction_source_reference TEXT;
ALTER TABLE user_facts ADD COLUMN forgotten_by VARCHAR(32);
ALTER TABLE user_facts ADD COLUMN content_version INTEGER NOT NULL DEFAULT 1;

-- Backfill origin_author and extraction_method from existing source column.
UPDATE user_facts SET origin_author = 'assistant', extraction_method = 'tool_extraction'
  WHERE source = 'ai';
UPDATE user_facts SET origin_author = 'user', extraction_method = 'user_direct'
  WHERE source = 'manual';
UPDATE user_facts SET origin_author = 'user', extraction_method = 'correction'
  WHERE source = 'user_corrected';

-- Indexes (regular, not partial — H2 compatibility).
CREATE INDEX idx_user_facts_origin ON user_facts (tenant_id, user_id, origin_author);
CREATE INDEX idx_user_facts_project_tenant ON user_facts (project_id, tenant_id);

-- fact_corrections: version tracking columns
ALTER TABLE fact_corrections ADD COLUMN original_version INTEGER;
ALTER TABLE fact_corrections ADD COLUMN new_version INTEGER;
ALTER TABLE fact_corrections ADD COLUMN corrected_by VARCHAR(32);

-- Backfill: all existing corrections were user-initiated.
UPDATE fact_corrections SET corrected_by = 'user' WHERE corrected_by IS NULL;

-- Memory extended features: tags, source tracking, access metrics
ALTER TABLE user_facts ADD COLUMN tags TEXT NOT NULL DEFAULT '';
ALTER TABLE user_facts ADD COLUMN source VARCHAR(32) NOT NULL DEFAULT 'ai';
ALTER TABLE user_facts ADD COLUMN last_accessed_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE user_facts ADD COLUMN access_count INTEGER NOT NULL DEFAULT 0;

CREATE INDEX idx_user_facts_source ON user_facts (tenant_id, user_id, source) WHERE forgotten = FALSE;

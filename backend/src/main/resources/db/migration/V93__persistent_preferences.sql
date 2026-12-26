-- Only a direct user action can opt an existing fact into automatic inclusion.
ALTER TABLE user_facts ADD COLUMN persistent_preference BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_user_facts_preferences
    ON user_facts (tenant_id, user_id, persistent_preference, forgotten, project_id, updated_at, id);

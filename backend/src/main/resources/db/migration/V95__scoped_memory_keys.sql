CREATE INDEX idx_memory_key_scope ON user_facts
    (tenant_id, user_id, single_value_key, forgotten, project_id, last_modified_by, updated_at);

-- V80: Composite index for scope-aware content deduplication during import.
-- Supports per-entry queries: existsActiveGlobalWithContent,
-- existsActiveProjectWithContent, existsForgottenWithContent.
-- Expression index on LOWER(content) omitted for H2 compatibility;
-- the content filter is applied in-row after the composite prefix narrows the scan.
CREATE INDEX idx_user_facts_content_scope
    ON user_facts (tenant_id, user_id, forgotten, project_id);

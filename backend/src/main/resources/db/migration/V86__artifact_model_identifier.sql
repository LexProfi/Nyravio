-- Existing public handles and version URLs must remain stable.
ALTER TABLE artifacts ADD COLUMN model_identifier VARCHAR(255);
UPDATE artifacts SET model_identifier = artifact_id;
ALTER TABLE artifacts ALTER COLUMN model_identifier SET NOT NULL;
CREATE UNIQUE INDEX uq_artifact_thread_identifier_version
    ON artifacts (tenant_id, thread_id, model_identifier, version);

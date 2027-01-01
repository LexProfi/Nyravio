-- Dispatch accounting survives removal of generated content. Existing files
-- count against their original windows when upgrading an active installation.
CREATE TABLE image_dispatch (
    id varchar(36) PRIMARY KEY,
    tenant_id varchar(128) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    user_id varchar(255) NOT NULL,
    dispatched_at timestamptz NOT NULL,
    requested integer NOT NULL,
    charged integer NOT NULL,
    received integer,
    state varchar(16) NOT NULL,
    model_id varchar(128),
    input_tokens bigint, output_tokens bigint, total_tokens bigint
);
CREATE INDEX idx_image_dispatch_tenant ON image_dispatch(tenant_id, dispatched_at);
CREATE INDEX idx_image_dispatch_user ON image_dispatch(tenant_id, user_id, dispatched_at);
INSERT INTO image_dispatch(id, tenant_id, user_id, dispatched_at, requested, charged, received, state)
SELECT id, tenant_id, user_id, created_at, 1, 1, 1, 'STORED'
FROM generated_images WHERE created_at > current_timestamp - interval '24 hours';

ALTER TABLE generated_images ADD COLUMN source_metadata text;
ALTER TABLE generated_images ADD COLUMN dispatch_id varchar(36);

-- Register staged files before writing. A committed delete, including a thread
-- cascade, queues its path for idempotent cleanup outside the transaction.
CREATE TABLE image_cleanup (
    path varchar(500) PRIMARY KEY,
    due_at timestamptz NOT NULL
);
CREATE INDEX idx_image_cleanup_due ON image_cleanup(due_at);
CREATE FUNCTION queue_generated_image_delete() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    INSERT INTO image_cleanup(path,due_at) VALUES (OLD.storage_reference, current_timestamp)
    ON CONFLICT(path) DO NOTHING;
    RETURN OLD;
END;
$$;
CREATE TRIGGER generated_image_removed AFTER DELETE ON generated_images
FOR EACH ROW EXECUTE FUNCTION queue_generated_image_delete();

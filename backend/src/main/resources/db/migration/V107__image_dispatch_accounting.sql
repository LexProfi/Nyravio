-- SPDX-License-Identifier: Apache-2.0
-- Dispatch accounting survives removal of generated content. Existing files
-- count against their original windows when upgrading an active installation.
CREATE TABLE image_dispatch (
    id varchar(36) PRIMARY KEY,
    tenant_id varchar(128) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    user_id varchar(255) NOT NULL,
    dispatched_at timestamp with time zone NOT NULL,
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
FROM generated_images WHERE created_at > current_timestamp - interval '1' day;

ALTER TABLE generated_images ADD COLUMN source_metadata text;
ALTER TABLE generated_images ADD COLUMN dispatch_id varchar(36);

-- A staged file has an expiry and no image. Publishing links it to its
-- image. A direct or cascading delete makes it eligible for cleanup again.
CREATE TABLE image_cleanup (
    path varchar(500) PRIMARY KEY,
    image_id varchar(36) REFERENCES generated_images(id) ON DELETE SET NULL,
    due_at timestamp with time zone NOT NULL
);
CREATE INDEX idx_image_cleanup_due ON image_cleanup(image_id, due_at);
INSERT INTO image_cleanup(path, image_id, due_at)
SELECT storage_reference, id, current_timestamp FROM generated_images;

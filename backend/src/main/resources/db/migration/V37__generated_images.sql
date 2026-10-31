-- Image generation metadata
CREATE TABLE generated_images (
    id                VARCHAR(36)  NOT NULL PRIMARY KEY,
    tenant_id         VARCHAR(128) NOT NULL REFERENCES tenants(id),
    thread_id         VARCHAR(255) NOT NULL REFERENCES chat_threads(id) ON DELETE CASCADE,
    message_id        VARCHAR(255),
    user_id           VARCHAR(255) NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    storage_reference VARCHAR(500) NOT NULL,
    generation_prompt TEXT         NOT NULL,
    revised_prompt    TEXT,
    provider_id       VARCHAR(128) NOT NULL,
    requested_width   INTEGER,
    requested_height  INTEGER,
    actual_width      INTEGER,
    actual_height     INTEGER,
    quality_tier      VARCHAR(32),
    style_hint        VARCHAR(32),
    mime_type         VARCHAR(64),
    byte_size         BIGINT,
    created_at        TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_gen_images_thread
    ON generated_images(thread_id, tenant_id);
CREATE INDEX idx_gen_images_user
    ON generated_images(user_id, tenant_id);
CREATE INDEX idx_gen_images_tenant_created
    ON generated_images(tenant_id, created_at);
CREATE INDEX idx_gen_images_user_created
    ON generated_images(tenant_id, user_id, created_at);

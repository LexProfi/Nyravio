-- SPDX-License-Identifier: Apache-2.0
-- Distinguish deliberate removal from a temporary read failure in saved conversations.
CREATE TABLE image_removals (
    image_id varchar(36) PRIMARY KEY,
    thread_id varchar(255) NOT NULL REFERENCES chat_threads(id) ON DELETE CASCADE,
    tenant_id varchar(128) NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    user_id varchar(255) NOT NULL REFERENCES users(id) ON DELETE CASCADE
);
CREATE INDEX idx_image_removals_thread ON image_removals(thread_id);

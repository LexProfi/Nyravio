/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */

CREATE TABLE file_uploads (
    id              VARCHAR(255)                 NOT NULL,
    tenant_id       VARCHAR(128)                 NOT NULL,
    owner_id        VARCHAR(255)                 NOT NULL,
    original_filename VARCHAR(500)               NOT NULL,
    storage_path    VARCHAR(1000)                NOT NULL,
    file_size       BIGINT                       NOT NULL,
    content_type    VARCHAR(128)                 NOT NULL DEFAULT 'application/octet-stream',
    status          VARCHAR(32)                  NOT NULL DEFAULT 'READY',
    created_at      TIMESTAMP WITH TIME ZONE     NOT NULL,
    deleted_at      TIMESTAMP WITH TIME ZONE,
    PRIMARY KEY (id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    FOREIGN KEY (owner_id) REFERENCES users(id)
);

CREATE INDEX idx_file_uploads_owner ON file_uploads(tenant_id, owner_id, status);

CREATE TABLE message_attachments (
    message_id      VARCHAR(255)                 NOT NULL,
    file_id         VARCHAR(255)                 NOT NULL,
    display_order   INTEGER                      NOT NULL DEFAULT 0,
    PRIMARY KEY (message_id, file_id),
    FOREIGN KEY (message_id) REFERENCES chat_messages(id) ON DELETE CASCADE,
    FOREIGN KEY (file_id) REFERENCES file_uploads(id)
);

CREATE INDEX idx_message_attachments_file ON message_attachments(file_id);

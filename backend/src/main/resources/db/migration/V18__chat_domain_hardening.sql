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

CREATE TABLE message_reactions (
    id              VARCHAR(255)                 NOT NULL,
    message_id      VARCHAR(255)                 NOT NULL,
    tenant_id       VARCHAR(128)                 NOT NULL,
    user_id         VARCHAR(255)                 NOT NULL,
    emoji           VARCHAR(32)                  NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE     NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (message_id) REFERENCES chat_messages(id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    UNIQUE (message_id, user_id, emoji)
);

CREATE INDEX idx_message_reactions_message ON message_reactions(message_id);

CREATE TABLE message_feedback (
    id              VARCHAR(255)                 NOT NULL,
    message_id      VARCHAR(255)                 NOT NULL,
    tenant_id       VARCHAR(128)                 NOT NULL,
    user_id         VARCHAR(255)                 NOT NULL,
    rating          VARCHAR(16)                  NOT NULL,
    comment         TEXT,
    created_at      TIMESTAMP WITH TIME ZONE     NOT NULL,
    updated_at      TIMESTAMP WITH TIME ZONE     NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (message_id) REFERENCES chat_messages(id) ON DELETE CASCADE,
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    UNIQUE (message_id, user_id)
);

CREATE INDEX idx_message_feedback_message ON message_feedback(message_id);

CREATE TABLE message_versions (
    id              VARCHAR(255)                 NOT NULL,
    message_id      VARCHAR(255)                 NOT NULL,
    content         TEXT                         NOT NULL,
    version_number  INTEGER                      NOT NULL,
    edited_at       TIMESTAMP WITH TIME ZONE     NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (message_id) REFERENCES chat_messages(id) ON DELETE CASCADE
);

CREATE INDEX idx_message_versions_message ON message_versions(message_id);

ALTER TABLE chat_messages ADD COLUMN active_generation BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE chat_messages ADD COLUMN truncated         BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE chat_messages ADD COLUMN edited            BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE chat_messages ADD COLUMN edit_count        INTEGER NOT NULL DEFAULT 0;

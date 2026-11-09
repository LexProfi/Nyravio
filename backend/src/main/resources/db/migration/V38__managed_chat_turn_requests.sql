/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */

CREATE TABLE chat_turn_requests (
    id          VARCHAR(36) NOT NULL PRIMARY KEY,
    thread_id   VARCHAR(255) NOT NULL REFERENCES chat_threads(id) ON DELETE CASCADE,
    tenant_id   VARCHAR(128) NOT NULL,
    owner_id    VARCHAR(255) NOT NULL,
    status      VARCHAR(16) NOT NULL,
    created_at  TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at  TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX idx_chat_turn_requests_running
    ON chat_turn_requests(thread_id, status);

-- Portable index for the active-branch query. Keep the predicate column
-- in the key instead of relying on a PostgreSQL-only partial-index WHERE.
CREATE INDEX idx_chat_messages_active_thread
    ON chat_messages(thread_id, truncated, created_at, id);

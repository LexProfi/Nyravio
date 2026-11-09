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

-- Portable PostgreSQL/H2 equivalent of a partial unique index.
-- A live operation claims its thread ID as a unique, non-null value.
-- Completed/failed operations clear the key and remain in the journal.
-- Both PostgreSQL and H2 (PostgreSQL mode) allow multiple NULL values
-- under an ordinary UNIQUE index.
ALTER TABLE chat_turn_requests
    ADD COLUMN active_thread_key VARCHAR(255);

UPDATE chat_turn_requests
   SET active_thread_key = thread_id
 WHERE status = 'IN_PROGRESS';

CREATE UNIQUE INDEX uq_chat_turn_requests_active_thread
    ON chat_turn_requests(active_thread_key);

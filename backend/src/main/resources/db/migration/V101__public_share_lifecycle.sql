-- Nyravio — Open-Source AI Workspace
--
-- Copyright (c) 2026 Aleksandr Listopad.
-- Developed by EvaCortex Lab.
--
-- Licensed under the Apache License, Version 2.0 (the "License");
-- You may not use this file except in compliance with the License.
-- You may obtain a copy of the License at:
--
--     https://www.apache.org/licenses/LICENSE-2.0
--
-- SPDX-License-Identifier: Apache-2.0

-- Previously issued credentials may already have been exposed. Keep the transcript and audit intact.
UPDATE chat_threads SET share_id = NULL, share_expires_at = NULL
 WHERE share_id IS NOT NULL OR share_expires_at IS NOT NULL;

ALTER TABLE tenants ADD COLUMN share_enabled BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE tenants ADD COLUMN share_ttl_hours INTEGER NOT NULL DEFAULT 168
 CHECK (share_ttl_hours BETWEEN 1 AND 8760);
ALTER TABLE tenants ADD COLUMN share_revision BIGINT NOT NULL DEFAULT 0;

-- share_id is now only a lookup digest. Ciphertext is for authenticated owner copy.
ALTER TABLE chat_threads ADD COLUMN publication_id VARCHAR(36);
ALTER TABLE chat_threads ADD COLUMN share_ciphertext TEXT;
ALTER TABLE chat_threads ADD COLUMN share_expired BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX idx_thread_publications ON chat_threads(tenant_id, publication_id);

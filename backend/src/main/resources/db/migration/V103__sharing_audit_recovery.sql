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

-- Only mandatory events that could not reach the audit table are held here.
CREATE TABLE sharing_audit_pending (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(128) NOT NULL,
    actor_id VARCHAR(255),
    action VARCHAR(64) NOT NULL,
    resource_type VARCHAR(64) NOT NULL,
    resource_id VARCHAR(255),
    details TEXT,
    source_address VARCHAR(45),
    content_hash VARCHAR(64),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_sharing_audit_pending ON sharing_audit_pending(tenant_id, created_at);

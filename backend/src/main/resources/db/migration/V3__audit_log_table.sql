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

-- Immutable append-only audit log. One entry per consequential action,
-- scoped to the tenant in which the action took place.

CREATE TABLE IF NOT EXISTS audit_log (
    id              UUID         NOT NULL PRIMARY KEY,
    tenant_id       VARCHAR(128) NOT NULL,
    actor_id        VARCHAR(255),
    action          VARCHAR(64)  NOT NULL,
    resource_type   VARCHAR(64)  NOT NULL,
    resource_id     VARCHAR(255),
    details         TEXT,
    source_address  VARCHAR(45),
    content_hash    VARCHAR(64),
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_audit_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
);

CREATE INDEX idx_audit_tenant_time   ON audit_log (tenant_id, created_at);
CREATE INDEX idx_audit_tenant_action ON audit_log (tenant_id, action);
CREATE INDEX idx_audit_tenant_actor  ON audit_log (tenant_id, actor_id);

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

-- Replace the unscoped admin_settings table (V1) with a tenant-scoped
-- configuration store that supports structured JSON values.

DROP TABLE IF EXISTS admin_settings;

CREATE TABLE admin_config (
    tenant_id    VARCHAR(128) NOT NULL,
    config_key   VARCHAR(255) NOT NULL,
    config_value TEXT,
    description  TEXT,
    updated_by   VARCHAR(255),
    updated_at   TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (tenant_id, config_key),
    CONSTRAINT fk_admin_config_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
);

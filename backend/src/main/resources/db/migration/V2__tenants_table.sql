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

-- Control-plane tenant registry table.
-- In single-tenant mode a single row is auto-provisioned at startup.

CREATE TABLE IF NOT EXISTS tenants (
    id           VARCHAR(128) NOT NULL PRIMARY KEY,
    display_name VARCHAR(255) NOT NULL,
    status       VARCHAR(32)  NOT NULL DEFAULT 'ACTIVE',
    created_at   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

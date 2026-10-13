-- Copyright 2026 Aleksandr Listopad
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

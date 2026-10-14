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

INSERT INTO tenants (id, display_name, status, created_at, updated_at)
SELECT 'default', 'Default Tenant', 'ACTIVE', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP
WHERE EXISTS (SELECT 1 FROM users)
  AND NOT EXISTS (SELECT 1 FROM tenants WHERE id = 'default');

CREATE TABLE users_new (
    id            VARCHAR(255) NOT NULL PRIMARY KEY,
    tenant_id     VARCHAR(128) NOT NULL,
    email         VARCHAR(255) NOT NULL,
    display_name  VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role          VARCHAR(50)  NOT NULL DEFAULT 'USER',
    enabled       BOOLEAN      NOT NULL DEFAULT TRUE,
    api_key_hash  VARCHAR(255),
    last_active   TIMESTAMP WITH TIME ZONE,
    created_at    TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at    TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_users_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    CONSTRAINT uq_users_tenant_email UNIQUE (tenant_id, email)
);

INSERT INTO users_new (id, tenant_id, email, display_name, password_hash,
                       role, enabled, api_key_hash, last_active, created_at, updated_at)
SELECT id, 'default', email, display_name, password_hash,
       role, enabled, api_key_hash, last_active, created_at, updated_at
FROM users;

DROP TABLE users;
ALTER TABLE users_new RENAME TO users;

CREATE INDEX idx_users_tenant_id ON users(tenant_id);

CREATE TABLE token_revocations (
    jti        VARCHAR(255) NOT NULL PRIMARY KEY,
    user_id    VARCHAR(255) NOT NULL,
    tenant_id  VARCHAR(128) NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_token_revocations_tenant FOREIGN KEY (tenant_id) REFERENCES tenants(id)
);

CREATE INDEX idx_token_revocations_expires ON token_revocations(expires_at);
CREATE INDEX idx_token_revocations_user ON token_revocations(user_id, tenant_id);

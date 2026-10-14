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

CREATE TABLE federation_providers (
    id                      VARCHAR(255) NOT NULL,
    tenant_id               VARCHAR(128) NOT NULL,
    provider_name           VARCHAR(255) NOT NULL,
    protocol                VARCHAR(16) NOT NULL,
    enabled                 BOOLEAN NOT NULL DEFAULT TRUE,
    issuer_url              TEXT,
    client_id               VARCHAR(512),
    client_secret_ref       TEXT,
    scopes                  VARCHAR(512) DEFAULT 'openid email profile',
    idp_entity_id           VARCHAR(1024),
    idp_sso_url             TEXT,
    sp_entity_id            VARCHAR(1024),
    idp_certificates        TEXT,
    email_attribute         VARCHAR(255) DEFAULT 'email',
    display_name_attribute  VARCHAR(255) DEFAULT 'name',
    role_attribute          VARCHAR(255),
    default_role            VARCHAR(50) DEFAULT 'USER',
    jit_provisioning        BOOLEAN NOT NULL DEFAULT TRUE,
    created_at              TIMESTAMP WITH TIME ZONE NOT NULL,
    updated_at              TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id),
    FOREIGN KEY (tenant_id) REFERENCES tenants(id),
    UNIQUE (tenant_id, provider_name)
);

CREATE TABLE sso_states (
    id              VARCHAR(255) NOT NULL,
    tenant_id       VARCHAR(128) NOT NULL,
    provider_id     VARCHAR(255) NOT NULL,
    protocol        VARCHAR(16) NOT NULL,
    code_verifier   TEXT,
    nonce           VARCHAR(255),
    redirect_uri    TEXT,
    user_id         VARCHAR(255),
    expires_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    created_at      TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (id)
);

CREATE INDEX idx_sso_states_expires ON sso_states(expires_at);

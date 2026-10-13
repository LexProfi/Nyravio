-- Copyright 2026 Aleksandr Listopad
-- SPDX-License-Identifier: Apache-2.0

-- Nyravio baseline schema
-- This migration establishes the foundational tables for single-tenant mode.

CREATE TABLE IF NOT EXISTS admin_settings (
    "key"       VARCHAR(255) NOT NULL PRIMARY KEY,
    "value"     TEXT,
    updated_by  VARCHAR(255),
    updated_at  TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS users (
    id           VARCHAR(255) NOT NULL PRIMARY KEY,
    email        VARCHAR(255) NOT NULL UNIQUE,
    display_name VARCHAR(255) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role         VARCHAR(50)  NOT NULL DEFAULT 'USER',
    enabled      BOOLEAN      NOT NULL DEFAULT TRUE,
    api_key_hash VARCHAR(255),
    last_active  TIMESTAMP WITH TIME ZONE,
    created_at   TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP,
    updated_at   TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP
);

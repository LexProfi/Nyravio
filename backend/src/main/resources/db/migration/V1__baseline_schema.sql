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

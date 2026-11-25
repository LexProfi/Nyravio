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
package ai.evacortex.nyravio.identity;

/**
 * Custom repository fragment for bulk token revocation.
 * Uses database-specific SQL: {@code ON CONFLICT (jti) DO NOTHING} on
 * PostgreSQL for atomic idempotency, {@code MERGE INTO} on H2.
 */
public interface BulkRevocationOperations {

    int bulkRevokeAccessTokens(String userId, String tenantId);

    int bulkRevokeRefreshTokens(String userId, String tenantId);

    int bulkRevokeAccessTokensExcluding(String userId, String tenantId, String excludeId);

    int bulkRevokeRefreshTokensExcluding(String userId, String tenantId, String excludeId);

    default int bulkRevokeTokens(String userId, String tenantId) {
        return bulkRevokeAccessTokens(userId, tenantId)
                + bulkRevokeRefreshTokens(userId, tenantId);
    }

    default int bulkRevokeTokensExcluding(String userId, String tenantId, String excludeId) {
        return bulkRevokeAccessTokensExcluding(userId, tenantId, excludeId)
                + bulkRevokeRefreshTokensExcluding(userId, tenantId, excludeId);
    }
}

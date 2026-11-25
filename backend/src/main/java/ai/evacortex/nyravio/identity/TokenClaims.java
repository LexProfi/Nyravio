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

import java.time.Instant;

public record TokenClaims(String subject, String tenantId, Role role, TokenType tokenType, String jti,
                          Instant expiresAt, long securityEpoch, String sessionId) {

    public TokenClaims(String subject, String tenantId, Role role, TokenType tokenType, String jti,
                       Instant expiresAt, long securityEpoch) {
        this(subject, tenantId, role, tokenType, jti, expiresAt, securityEpoch, null);
    }

    public TokenClaims(String subject, String tenantId, Role role, TokenType tokenType, String jti,
                       Instant expiresAt) {
        this(subject, tenantId, role, tokenType, jti, expiresAt, 0, null);
    }
}

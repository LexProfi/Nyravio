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

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record LoginResponse(
        String accessToken,
        String refreshToken,
        long expiresIn,
        String userId,
        String displayName,
        String role,
        String avatarUrl,
        String trustedDeviceToken,
        String csrfToken
) {
    public LoginResponse(String accessToken, String refreshToken, long expiresIn,
                         String userId, String displayName, String role) {
        this(accessToken, refreshToken, expiresIn, userId, displayName, role, null, null, null);
    }

    public LoginResponse(String accessToken, String refreshToken, long expiresIn,
                         String userId, String displayName, String role,
                         String avatarUrl) {
        this(accessToken, refreshToken, expiresIn, userId, displayName, role, avatarUrl, null, null);
    }

    public LoginResponse(String accessToken, String refreshToken, long expiresIn,
                         String userId, String displayName, String role,
                         String avatarUrl, String trustedDeviceToken) {
        this(accessToken, refreshToken, expiresIn, userId, displayName, role,
                avatarUrl, trustedDeviceToken, null);
    }

    /**
     * Returns a copy with refreshToken and trustedDeviceToken nulled out,
     * so they are omitted from JSON serialization ({@code @JsonInclude(NON_NULL)}).
     * Use this before returning the response to the client — the actual tokens
     * should be set as HttpOnly cookies instead.
     */
    public LoginResponse withoutSecrets() {
        return new LoginResponse(accessToken, null, expiresIn, userId, displayName, role,
                avatarUrl, null, csrfToken);
    }
}

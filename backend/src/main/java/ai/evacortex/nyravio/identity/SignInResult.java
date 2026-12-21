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

/** A normal rejection can commit failed-attempt counters without issuing credentials. */
sealed interface SignInResult {
    enum Rejection implements SignInResult { INVALID_CREDENTIALS, SSO_REQUIRED, SESSION_MISMATCH }

    record Challenge(String pendingToken, long expiresIn) implements SignInResult {
        @Override public String toString() { return "MFA challenge"; }
    }

    record Granted(TokenPair tokens, String sessionId, String userId, String displayName, Role role,
                   String avatarFileId, String trustedDeviceToken) implements SignInResult {
        Granted(TokenPair tokens, String sessionId, User user, String trustedDeviceToken) {
            this(tokens, sessionId, user.getId(), user.getDisplayName(), user.getRole(),
                    user.getAvatarFileId(), trustedDeviceToken);
        }

        @Override public String toString() { return "Authenticated session"; }
    }
}

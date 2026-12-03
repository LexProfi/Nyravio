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
 * Optional request body for the logout endpoint. The {@code sessionId}
 * field declares which session the client intends to terminate. The
 * server validates that at least one credential (Bearer token or refresh
 * cookie) references this exact session before authorizing revocation.
 *
 * <p>Session ID is a non-secret identifier, not a credential — knowing
 * it alone does not grant the right to revoke a session. When no
 * credential matches the target, the server returns 403 Forbidden.
 *
 * <p>When the field is absent or blank, the server falls back to
 * credential-based session resolution (Bearer priority) for backward
 * compatibility.
 */
public record LogoutRequest(String sessionId) {}

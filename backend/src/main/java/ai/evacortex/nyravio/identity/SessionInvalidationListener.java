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

import java.util.Map;
import java.util.Set;

public interface SessionInvalidationListener {

    void disconnectBySession(String tenantId, String sessionId);

    void disconnectUserExceptSession(String tenantId, String userId,
                                     String keepSessionId);

    void disconnectUser(String tenantId, String userId,
                        String excludeConnectionId);

    Map<String, Set<String>> activeSessionsByTenant();

    boolean isSessionRevoked(String sessionId);
}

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
package ai.evacortex.nyravio.toolserver;

import java.time.Instant;

public record ToolTrustPreferenceResponse(
        String qualifiedToolName,
        TrustLevel trustLevel,
        Instant updatedAt, boolean sessionReset) {

    static ToolTrustPreferenceResponse from(
            ToolTrustPreference pref) {
        return new ToolTrustPreferenceResponse(
                pref.getQualifiedToolName(),
                pref.getTrustLevel(),
                pref.getUpdatedAt(), pref.isSessionReset());
    }
}

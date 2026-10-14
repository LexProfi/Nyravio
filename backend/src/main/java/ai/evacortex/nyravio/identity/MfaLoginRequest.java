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

import jakarta.validation.constraints.NotBlank;

public record MfaLoginRequest(
        @NotBlank String mfaPendingToken,
        String totpCode,
        String recoveryCode,
        Boolean trustDevice
) {
    public boolean shouldTrustDevice() {
        return Boolean.TRUE.equals(trustDevice);
    }
}

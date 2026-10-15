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
package ai.evacortex.nyravio.llm;

import ai.evacortex.nyravio.error.CorrelationFilter;
import ai.evacortex.nyravio.identity.TokenClaims;
import org.springframework.mock.web.MockHttpServletRequest;

class StubHttpServletRequest extends MockHttpServletRequest {

    StubHttpServletRequest(TokenClaims claims, String correlationId) {
        super("POST", "/api/v1/chat/completions");
        if (claims != null) {
            setAttribute("tokenClaims", claims);
        }
        if (correlationId != null) {
            setAttribute(CorrelationFilter.ATTRIBUTE, correlationId);
        }
    }
}

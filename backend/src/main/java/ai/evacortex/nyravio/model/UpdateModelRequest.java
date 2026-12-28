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
package ai.evacortex.nyravio.model;

import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record UpdateModelRequest(
        @Size(max = 500) String displayName,
        @Size(max = 500) String baseModelId,
        @Size(max = 1000) String shortDescription,
        String longDescription,
        String providerConnectionId,
        String customSystemPrompt,
        PromptProfile promptProfile,
        String parameterOverrides,
        String capabilities,
        @tools.jackson.databind.annotation.JsonDeserialize(using = ai.evacortex.nyravio.common.StrictInteger.class)
        @jakarta.validation.constraints.Positive Integer contextWindow,
        @tools.jackson.databind.annotation.JsonDeserialize(using = ai.evacortex.nyravio.common.StrictInteger.class)
        @jakarta.validation.constraints.Positive Integer maxOutputTokens,
        ModelVisibility visibility,
        String accessGroupIds,
        Boolean pinned,
        @tools.jackson.databind.annotation.JsonDeserialize(using = ai.evacortex.nyravio.common.StrictInteger.class)
        Integer displayOrder,
        String tags,
        @jakarta.validation.constraints.PositiveOrZero BigDecimal pricingInputPerM,
        @jakarta.validation.constraints.PositiveOrZero BigDecimal pricingOutputPerM,
        String costTier,
        String iconBadge,
        Boolean locked,
        String metadata,
        java.util.Set<String> clearFields
) {
    boolean clears(String field) {
        return clearFields != null && clearFields.contains(field);
    }
}

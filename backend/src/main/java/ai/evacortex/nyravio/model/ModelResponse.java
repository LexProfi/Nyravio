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

import java.math.BigDecimal;
import java.time.Instant;

public record ModelResponse(
        String id,
        String ownerId,
        String displayName,
        String shortDescription,
        String longDescription,
        String baseModelId,
        String providerConnectionId,
        String customSystemPrompt,
        PromptProfile promptProfile,
        String parameterOverrides,
        String capabilities,
        Integer contextWindow,
        Integer maxOutputTokens,
        ModelVisibility visibility,
        String accessGroupIds,
        boolean defaultModel,
        boolean pinned,
        int displayOrder,
        String tags,
        BigDecimal pricingInputPerM,
        BigDecimal pricingOutputPerM,
        String costTier,
        String iconBadge,
        boolean locked,
        boolean deleted,
        Instant deletedAt,
        ModelOrigin origin,
        String metadata,
        Instant createdAt,
        Instant updatedAt,
        String updatedBy,
        Integer effectiveWindow,
        Integer automaticReserve
) {
    public static ModelResponse from(RegisteredModel model) {
        return from(model, true, null);
    }

    static ModelResponse from(RegisteredModel model, boolean admin, ModelCapacity policy) {
        Integer window = policy == null || model.getContextWindow() == null || model.getContextWindow() <= 0
                ? null : policy.effectiveWindow(model.getContextWindow());
        return new ModelResponse(
                model.getId(),
                model.getOwnerId(),
                model.getDisplayName(),
                model.getShortDescription(),
                model.getLongDescription(),
                model.getBaseModelId(),
                admin ? model.getProviderConnectionId() : null,
                admin ? model.getCustomSystemPrompt() : null,
                model.getPromptProfile(),
                admin ? model.getParameterOverrides() : null,
                model.getCapabilities(),
                model.getContextWindow(),
                model.getMaxOutputTokens(),
                model.getVisibility(),
                admin ? model.getAccessGroupIds() : null,
                model.isDefaultModel(),
                model.isPinned(),
                model.getDisplayOrder(),
                model.getTags(),
                model.getPricingInputPerM(),
                model.getPricingOutputPerM(),
                model.getCostTier(),
                model.getIconBadge(),
                model.isLocked(),
                model.isDeleted(),
                model.getDeletedAt(),
                model.getOrigin(),
                admin ? model.getMetadata() : null,
                model.getCreatedAt(),
                model.getUpdatedAt(),
                model.getUpdatedBy(), window,
                window == null ? null : policy.automaticReserve(window, model.getMaxOutputTokens()));
    }
}

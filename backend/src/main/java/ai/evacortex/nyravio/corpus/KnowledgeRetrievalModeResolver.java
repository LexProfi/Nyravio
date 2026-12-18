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
package ai.evacortex.nyravio.corpus;

import ai.evacortex.nyravio.admin.AdminConfigEntry;
import ai.evacortex.nyravio.admin.AdminConfigRepository;
import ai.evacortex.nyravio.model.ModelCapability;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class KnowledgeRetrievalModeResolver {

    private static final Logger log =
            LoggerFactory.getLogger(KnowledgeRetrievalModeResolver.class);

    static final String ADMIN_CONFIG_KEY = "knowledge-retrieval.mode";

    private final KnowledgeRetrievalProperties properties;
    private final AdminConfigRepository adminConfigRepository;
    private final ModelRepository modelRepository;
    private final ObjectMapper objectMapper;

    public KnowledgeRetrievalModeResolver(
            KnowledgeRetrievalProperties properties,
            AdminConfigRepository adminConfigRepository,
            ModelRepository modelRepository,
            ObjectMapper objectMapper) {
        this.properties = properties;
        this.adminConfigRepository = adminConfigRepository;
        this.modelRepository = modelRepository;
        this.objectMapper = objectMapper;
    }

    public static final String REQUEST_MODE = "nyravio.retrieval_mode";
    public static final String UNAVAILABLE = "UNAVAILABLE";

    public KnowledgeRetrievalMode resolve(String tenantId, String modelIdentifier) {
        return resolve(tenantId, modelIdentifier, null);
    }

    public KnowledgeRetrievalMode resolve(String tenantId, String modelIdentifier, String resolvedModelId) {
        try {
            if (tenantId == null || tenantId.isBlank()) {
                return null;
            }
            if (resolvedModelId != null) {
                RegisteredModel model = modelRepository.findByIdAndTenantId(resolvedModelId, tenantId)
                        .filter(candidate -> !candidate.isDeleted()).orElseThrow();
                KnowledgeRetrievalMode modelMode = modelMode(model);
                if (modelMode != null) {
                    return modelMode;
                }
            } else if (modelRepository.existsByTenantIdAndDeletedFalse(tenantId)) {
                return null;
            }
            var configured = adminConfigRepository.findByTenantIdAndConfigKey(tenantId, ADMIN_CONFIG_KEY);
            return configured.isEmpty() ? properties.mode() : tenantMode(configured.get().getConfigValue());
        } catch (RuntimeException e) {
            log.warn("Knowledge retrieval policy unavailable for tenant {}", tenantId);
            return null;
        }
    }

    private KnowledgeRetrievalMode modelMode(RegisteredModel model) {
        String capabilities = model.getCapabilities();
        if (capabilities == null || capabilities.isBlank()) {
            return null;
        }
        if (!capabilities.strip().startsWith("{")) {
            // Model management stores capability flags as comma-separated enum names.
            // They carry no retrieval override, so retain the tenant policy.
            for (String capability : capabilities.split(",", -1)) {
                ModelCapability.valueOf(capability.strip().toUpperCase(Locale.ROOT));
            }
            return null;
        }
        JsonNode node = objectMapper.readTree(capabilities);
        if (!node.isObject()) {
            throw new IllegalArgumentException("Model capabilities must be an object");
        }
        JsonNode explicit = node.get("knowledgeRetrievalMode");
        if (explicit != null) {
            return parse(explicit.asString());
        }
        JsonNode disabled = node.get("retrievalDisabled");
        if (disabled != null && !disabled.isBoolean()) {
            throw new IllegalArgumentException("Invalid retrievalDisabled capability");
        }
        return disabled != null && disabled.booleanValue() ? KnowledgeRetrievalMode.OFF : null;
    }

    private KnowledgeRetrievalMode tenantMode(String value) {
        String trimmed = value.strip();
        return trimmed.startsWith("{") ? parse(objectMapper.readTree(trimmed).get("mode").asString())
                : parse(trimmed);
    }

    private static KnowledgeRetrievalMode parse(String value) {
        return KnowledgeRetrievalMode.valueOf(value.strip().toUpperCase(Locale.ROOT));
    }
}

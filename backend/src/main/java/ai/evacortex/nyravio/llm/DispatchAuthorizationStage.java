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

import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.model.ModelCapability;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.ModelService;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import java.util.Map;
import java.util.Objects;
import org.springframework.stereotype.Service;

@Service
final class DispatchAuthorizationStage implements PipelineStage {
    private final ModelRepository models;
    private final ModelService modelService;
    private final ThreadService threads;
    private final ProjectAccessPolicy projects;
    private final UserRepository users;
    private final ProviderCatalogueService providers;

    DispatchAuthorizationStage(ModelRepository models, ModelService modelService,
                               ThreadService threads, ProjectAccessPolicy projects, UserRepository users,
                               ProviderCatalogueService providers) {
        this.providers = providers;
        this.models = models;
        this.modelService = modelService;
        this.threads = threads;
        this.projects = projects;
        this.users = users;
    }

    @Override
    public int priority() {
        return Integer.MAX_VALUE - 1;
    }

    @Override
    public StageCategory category() {
        return StageCategory.REQUIRED;
    }

    @Override
    public ChatCompletionRequest preDispatch(ChatCompletionRequest request, ProviderRoute route) {
        return request;
    }

    @Override
    public ChatCompletionRequest beforeModelDispatch(ChatCompletionRequest request, ProviderRoute route) {
        String tenant = route.tenantId();
        if (tenant == null || tenant.isBlank()) {
            throw new IllegalStateException("Model dispatch tenant is unavailable");
        }
        var aux = request.auxiliaryFields() == null ? Map.<String, String>of() : request.auxiliaryFields();
        var metadata = request.metadata();
        String user = metadata == null ? null : metadata.userId();
        String project = metadata == null ? null : metadata.projectId();
        String modelId = aux.get(PipelineRequestKeys.RESOLVED_MODEL_ID);
        String chatId = aux.get("chat_id");
        Role role = null;
        if (user != null && !user.isBlank()) {
            var account = users.findById(user)
                    .filter(candidate -> tenant.equals(candidate.getTenantId()) && candidate.isEnabled())
                    .orElseThrow(() -> new IllegalStateException("Model dispatch principal is unavailable"));
            role = account.getRole();
            if (role == null) {
                throw new IllegalStateException("Model dispatch principal role is unavailable");
            }
            metadata = new RequestMetadata(user, project, metadata.correlationId(), role, java.util.Set.of(), metadata.provenance());
        } else if (user != null || modelId != null || chatId != null || project != null) {
            throw new IllegalStateException("Model dispatch principal is unavailable");
        }
        var validatedAux = new java.util.HashMap<>(aux);
        boolean supportsTools = false;
        Integer contextWindow = null;
        if (modelId != null) {
            var model = modelService.getModel(modelId, tenant, user, role);
            var current = ModelCapability.parse(model.getCapabilities());
            // A fresh turn can adopt the current wire format. Tool exchanges must keep their original protocol.
            if (!current.equals(request.capabilities())
                    && request.messages().stream().anyMatch(message -> message.role() == LlmRole.TOOL)) {
                throw new IllegalStateException("Model capabilities changed during execution");
            }
            metadata = metadata.withCapabilities(current);
            contextWindow = model.getContextWindow();
            // A changed ceiling must not be bypassed by an in-flight tool continuation.
            Integer ceiling = model.getMaxOutputTokens();
            if (ceiling != null && ceiling > 0) {
                int output = Objects.requireNonNullElse(request.maxOutputTokens(), 0);
                if (output <= 0 || output > ceiling) {
                    throw new IllegalStateException("Model output limit changed during execution");
                }
            }
            // Do not expand beyond either the original or the current registration.
            String previous = aux.get(PipelineRequestKeys.MODEL_OUTPUT_LIMIT);
            if (previous != null && ceiling != null && ceiling > 0) {
                validatedAux.put(PipelineRequestKeys.MODEL_OUTPUT_LIMIT,
                        Integer.toString(Math.min(ceiling, Integer.parseInt(previous))));
            }
            supportsTools = request.supportsTools() && ModelCapability.allowsTools(current);
            if (route.connection() == null || !providers.getCatalogue().contains(route.connection())) {
                throw new IllegalStateException("Provider configuration changed during execution");
            }
            if ((model.getBaseModelId() != null && !Objects.equals(model.getBaseModelId(), request.modelIdentifier()))
                    || (model.getProviderConnectionId() != null
                        && (route.connection() == null || !model.getProviderConnectionId()
                                .equals(String.valueOf(route.connection().connectionIndex()))))) {
                throw new IllegalStateException("Resolved model route changed during execution");
            }
        } else if (models.existsByTenantId(tenant)) {
            throw new IllegalStateException("Registered model identity is unavailable");
        }
        if (chatId != null && !chatId.isBlank()) {
            var thread = threads.getThread(chatId, tenant, user);
            if (!Objects.equals(thread.getProjectId(), project)) {
                throw new IllegalStateException("Conversation scope changed during execution");
            }
        }
        if (project != null && !projects.canAccess(tenant, user, project)) {
            throw new IllegalStateException("Project access is unavailable");
        }
        validatedAux.put(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS, Boolean.toString(supportsTools));
        validatedAux.put(PipelineRequestKeys.DISPATCH_CONTEXT_WINDOW,
                contextWindow == null ? "" : contextWindow.toString());
        return new ChatCompletionRequest(request.modelIdentifier(), request.messages(), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(), supportsTools ? request.tools() : java.util.List.of(), request.responseFormat(),
                request.thinkingBudget(), request.routingHints(), metadata, Map.copyOf(validatedAux));
    }
}

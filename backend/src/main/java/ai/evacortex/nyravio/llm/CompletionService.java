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

import ai.evacortex.nyravio.agent.AgentOrchestrationConfig;
import ai.evacortex.nyravio.agent.AgentTaskOrchestrator;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.model.ModelNotFoundException;
import ai.evacortex.nyravio.model.ModelService;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.scheduler.Schedulers;

@Service
public class CompletionService {

    private static final Logger log = LoggerFactory.getLogger(CompletionService.class);
    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(5);
    private static final int ERROR_BODY_LIMIT = 2048;

    private final ProviderCatalogueService catalogueService;
    private final LlmRouter router;
    private final Map<ProviderType, LlmAdapter> adapters;
    private final ProviderAuthenticator authenticator;
    private final PromptPipeline pipeline;
    private final ToolLoopOrchestrator orchestrator;
    private final AgentTaskOrchestrator agentOrchestrator;
    private final AgentOrchestrationConfig agentConfig;
    private final ModelRepository modelRepository;
    private final ModelService modelService;
    private final HttpClient httpClient;

    @Autowired
    public CompletionService(ProviderCatalogueService catalogueService,
                             LlmRouter router,
                             List<LlmAdapter> adapterList,
                             ProviderAuthenticator authenticator,
                             PromptPipeline pipeline,
                             ToolLoopOrchestrator orchestrator,
                             AgentTaskOrchestrator agentOrchestrator,
                             AgentOrchestrationConfig agentConfig,
                             ModelRepository modelRepository,
                             ModelService modelService) {
        this.catalogueService = catalogueService;
        this.router = router;
        this.adapters = adapterList != null
                ? Collections.unmodifiableMap(adapterList.stream().collect(
                        Collectors.toMap(LlmAdapter::providerType, Function.identity())))
                : Collections.emptyMap();
        this.authenticator = authenticator;
        this.pipeline = pipeline;
        this.orchestrator = orchestrator;
        this.agentOrchestrator = agentOrchestrator;
        this.agentConfig = agentConfig;
        this.modelRepository = modelRepository;
        this.modelService = modelService;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
                .build();
        log.info("CompletionService initialized with {} adapter(s): {}",
                adapters.size(), adapters.keySet());
    }

    // Kept for legacy manually-instantiated tests and callers.
    public CompletionService(ProviderCatalogueService catalogueService,
                             LlmRouter router,
                             List<LlmAdapter> adapterList,
                             ProviderAuthenticator authenticator,
                             PromptPipeline pipeline,
                             ToolLoopOrchestrator orchestrator,
                             AgentTaskOrchestrator agentOrchestrator,
                             AgentOrchestrationConfig agentConfig,
                             ModelRepository modelRepository) {
        this(catalogueService, router, adapterList, authenticator,
                pipeline, orchestrator, agentOrchestrator, agentConfig,
                modelRepository, (ModelService) null);
    }

    CompletionService(ProviderCatalogueService catalogueService,
                      LlmRouter router,
                      List<LlmAdapter> adapterList,
                      ProviderAuthenticator authenticator,
                      PromptPipeline pipeline,
                      ToolLoopOrchestrator orchestrator,
                      AgentTaskOrchestrator agentOrchestrator,
                      AgentOrchestrationConfig agentConfig,
                      ModelRepository modelRepository,
                      HttpClient httpClient) {
        this.catalogueService = catalogueService;
        this.router = router;
        this.adapters = adapterList != null
                ? Collections.unmodifiableMap(adapterList.stream().collect(
                        Collectors.toMap(LlmAdapter::providerType, Function.identity())))
                : Collections.emptyMap();
        this.authenticator = authenticator;
        this.pipeline = pipeline;
        this.orchestrator = orchestrator;
        this.agentOrchestrator = agentOrchestrator;
        this.agentConfig = agentConfig;
        this.modelRepository = modelRepository;
        this.modelService = null;
        this.httpClient = httpClient;
        log.info("CompletionService initialized with {} adapter(s): {}",
                adapters.size(), adapters.keySet());
    }

    public Flux<StreamEvent> complete(ChatCompletionRequest request) {
        String tenantId = TenantContext.require();
        List<ProviderConnection> catalogue = catalogueService.getCatalogue();

        ChatCompletionRequest resolved = resolveModel(request, catalogue, tenantId);

        ProviderRoute route = router.resolve(resolved, catalogue, tenantId)
                .orElseThrow(() -> new NoProviderConfiguredException(
                        resolved.modelIdentifier()));

        LlmAdapter adapter = adapters.get(route.connection().providerType());
        if (adapter == null) {
            throw new NoAdapterConfiguredException(
                    route.connection().providerType());
        }

        ChatCompletionRequest prepared =
                pipeline.applyPreDispatch(resolved, route);

        log.info("Dispatching completion (model={}, provider={}, connection={})",
                prepared.modelIdentifier(),
                route.connection().providerType(),
                route.connection().connectionIndex());

        ToolDispatchContext toolContext =
                buildToolContext(route, prepared);

        boolean agentMode = isAgentMode(resolved) && agentConfig.isEnabled();

        Flux<StreamEvent> raw = agentMode
                ? agentOrchestrator.execute(
                        prepared, route, adapter, toolContext, this::dispatch)
                : orchestrator.execute(
                        prepared, route, adapter, toolContext, this::dispatch);

        return pipeline.wrapStream(raw);
    }

    Flux<StreamEvent> dispatch(ChatCompletionRequest request,
                               ProviderRoute route,
                               LlmAdapter adapter) {
        return Flux.<StreamEvent>defer(() -> {
            try {
                ChatCompletionRequest validated = pipeline.validateFinalRequest(request, route);
                if (validated == null) {
                    throw new IllegalStateException("Final context validation returned null");
                }
                String body = adapter.translateRequest(validated, route);
                String endpoint = adapter.resolveEndpoint(route, request);
                String url = route.connection().baseUrl() + endpoint;

                HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .header("Content-Type", "application/json")
                        .header("Accept", "text/event-stream");

                adapter.defaultHeaders().forEach(requestBuilder::header);

                authenticator.apply(requestBuilder, route.connection(),
                        route.tenantId(), route.correlationId());

                applyCustomHeaders(requestBuilder, route.connection());

                HttpResponse<InputStream> response = httpClient.send(
                        requestBuilder.build(),
                        HttpResponse.BodyHandlers.ofInputStream());

                if (response.statusCode() >= 400) {
                    String errorBody = readErrorBody(response.body());
                    log.warn("Provider HTTP {} for {} connection {}: {}",
                            response.statusCode(),
                            route.connection().providerType(),
                            route.connection().connectionIndex(),
                            errorBody);
                    String detail = extractProviderErrorDetail(
                            response.statusCode(), errorBody);
                    return Flux.just(new StreamEvent.FinishEvent(
                            FinishReason.ERROR, detail));
                }

                return adapter.translateStream(route, response.body());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.warn("Provider dispatch interrupted for {} connection {}",
                        route.connection().providerType(),
                        route.connection().connectionIndex());
                return Flux.just(new StreamEvent.FinishEvent(
                        FinishReason.ERROR,
                        "Model provider is currently unavailable"));
            } catch (IOException e) {
                log.warn("Provider dispatch failed for {} connection {}: {}",
                        route.connection().providerType(),
                        route.connection().connectionIndex(),
                        e.getMessage());
                return Flux.just(new StreamEvent.FinishEvent(
                        FinishReason.ERROR,
                        "Model provider is currently unavailable"));
            }
        }).subscribeOn(Schedulers.boundedElastic());
    }

    private ChatCompletionRequest resolveModel(
            ChatCompletionRequest request,
            List<ProviderConnection> catalogue,
            String tenantId) {
        String modelId = request.modelIdentifier();
        if (modelId == null || modelId.isBlank() || modelRepository == null) {
            return withoutUntrustedRouting(request);
        }

        // If a tenant uses the registered-model catalogue, raw provider
        // identifiers are not an authorization bypass. An apparently unknown
        // ID must fail closed rather than select an arbitrary enabled route.
        RequestMetadata principal = request.metadata();
        List<RegisteredModel> tenantModels =
                modelRepository.findAllByTenantIdAndDeletedFalse(tenantId);
        if (tenantModels.isEmpty()) {
            return withoutUntrustedRouting(request);
        }
        if (modelService == null || principal == null
                || principal.userId() == null || principal.userId().isBlank()) {
            throw new ModelNotFoundException();
        }
        Role role = principal.role() != null ? principal.role() : Role.USER;
        Optional<RegisteredModel> byId =
                modelRepository.findByIdAndTenantId(modelId, tenantId);
        RegisteredModel model;
        if (byId.isPresent()) {
            // getModel checks deleted and all PRIVATE/GROUP/OPERATOR policies.
            model = modelService.getModel(
                    modelId, tenantId, principal.userId(), role);
        } else {
            // A baseModelId may be shared by several registered records.
            // Choose only among this user's visible records, never the
            // globally first (possibly private) registered model.
            model = modelService.listModels(
                            tenantId, principal.userId(), role).stream()
                    .filter(candidate -> modelId.equals(candidate.getBaseModelId()))
                    .findFirst()
                    .orElseThrow(ModelNotFoundException::new);
        }
        String baseModelId = model.getBaseModelId() != null
                ? model.getBaseModelId() : modelId;

        // Build authoritative routing hints from model's provider connection
        RoutingHints hints = null;
        if (model.getProviderConnectionId() != null) {
            try {
                int connectionIndex =
                        Integer.parseInt(model.getProviderConnectionId());
                ProviderConnection matched = catalogue.stream()
                        .filter(ProviderConnection::enabled)
                        .filter(c -> c.connectionIndex() == connectionIndex)
                        .findFirst()
                        .orElse(null);
                if (matched != null) {
                    hints = new RoutingHints(
                            connectionIndex, matched.providerType(),
                            false, true);
                } else {
                    throw new NoProviderConfiguredException(baseModelId);
                }
            } catch (NumberFormatException invalidConnection) {
                throw new NoProviderConfiguredException(baseModelId);
            }
        }

        java.util.Map<String, String> safeAux = new java.util.HashMap<>(
                request.auxiliaryFields() != null ? request.auxiliaryFields() : java.util.Map.of());
        safeAux.put("nyravio.resolved_model_id", model.getId());
        return new ChatCompletionRequest(
                baseModelId,
                request.messages(),
                request.streaming(),
                request.samplingParameters(),
                request.maxOutputTokens(),
                request.tools(),
                request.responseFormat(),
                request.thinkingBudget(),
                hints,
                request.metadata(),
                java.util.Map.copyOf(safeAux));
    }

    private static ChatCompletionRequest withoutUntrustedRouting(
            ChatCompletionRequest request) {
        if (request.routingHints() == null) {
            return request;
        }
        return new ChatCompletionRequest(
                request.modelIdentifier(), request.messages(), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(),
                request.tools(), request.responseFormat(),
                request.thinkingBudget(), null, request.metadata(),
                request.auxiliaryFields());
    }

    private static boolean isAgentMode(ChatCompletionRequest request) {
        return request.auxiliaryFields() != null
                && "true".equalsIgnoreCase(
                        request.auxiliaryFields().get("agent_mode"));
    }

    private ToolDispatchContext buildToolContext(
            ProviderRoute route,
            ChatCompletionRequest request) {
        RequestMetadata meta = request.metadata();
        String chatId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("chat_id") : null;
        return new ToolDispatchContext(
                route.tenantId(),
                meta != null ? meta.userId() : null,
                meta != null ? meta.projectId() : null,
                route.correlationId(),
                chatId,
                null,
                request.tools() == null ? java.util.Set.of()
                        : request.tools().stream()
                                .map(ToolDefinition::name)
                                .collect(java.util.stream.Collectors.toUnmodifiableSet()),
                null,
                request.auxiliaryFields() != null
                        && request.auxiliaryFields().containsKey("nyravio.request_id")
                        ? request.auxiliaryFields().get("nyravio.request_id")
                        : route.correlationId());
    }

    private void applyCustomHeaders(HttpRequest.Builder builder,
                                    ProviderConnection connection) {
        Map<String, String> customHeaders = connection.customHeaders();
        if (customHeaders != null) {
            customHeaders.forEach(builder::header);
        }
    }

    private String extractProviderErrorDetail(int statusCode,
                                                String errorBody) {
        String parsed = parseProviderMessage(errorBody);
        if (parsed != null) {
            return parsed;
        }
        return switch (statusCode) {
            case 401 -> "Authentication failed — check your API key";
            case 402 -> "Insufficient credits or payment required";
            case 403 -> "Access denied by the model provider";
            case 404 -> "Model or endpoint not found at the provider";
            case 429 -> "Rate limit exceeded — please wait and try again";
            case 500, 502, 503 -> "Model provider is temporarily unavailable";
            default -> "Model provider returned HTTP " + statusCode;
        };
    }

    private String parseProviderMessage(String errorBody) {
        if (errorBody == null || errorBody.isBlank()) {
            return null;
        }
        String extracted = extractJsonStringField(errorBody, "message");
        return (extracted != null && !extracted.isBlank()) ? extracted : null;
    }

    private String extractJsonStringField(String json, String field) {
        String key = "\"" + field + "\"";
        int idx = json.indexOf(key);
        if (idx < 0) return null;
        int colon = json.indexOf(':', idx + key.length());
        if (colon < 0) return null;
        int quote = json.indexOf('"', colon + 1);
        if (quote < 0) return null;
        int end = quote + 1;
        while (end < json.length()) {
            char c = json.charAt(end);
            if (c == '"') return json.substring(quote + 1, end);
            if (c == '\\') end++; // skip escaped char
            end++;
        }
        return null;
    }

    private String readErrorBody(InputStream body) {
        try (body) {
            byte[] bytes = body.readNBytes(ERROR_BODY_LIMIT);
            return new String(bytes, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "(could not read error body)";
        }
    }
}

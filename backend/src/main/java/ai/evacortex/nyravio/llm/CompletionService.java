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
import ai.evacortex.nyravio.common.AsyncContextSnapshot;
import ai.evacortex.nyravio.corpus.DocumentCitationService;
import ai.evacortex.nyravio.corpus.DocumentEvidence;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.model.ModelCapability;
import ai.evacortex.nyravio.model.ModelNotFoundException;
import ai.evacortex.nyravio.model.ModelRepository;
import ai.evacortex.nyravio.model.ModelService;
import ai.evacortex.nyravio.model.RegisteredModel;
import ai.evacortex.nyravio.net.BoundedBodyHandler;
import ai.evacortex.nyravio.net.OutboundEndpointValidator;
import ai.evacortex.nyravio.net.SsrfSafeTransport;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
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
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

@Service
public class CompletionService {

    private static final Logger log = LoggerFactory.getLogger(CompletionService.class);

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
    private final OutboundEndpointValidator endpointValidator;
    private final SsrfSafeTransport transport;
    private final HttpClient httpClient;
    private final CompletionProperties completionProperties;

    @Autowired
    private DocumentCitationService documentCitations;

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
                             ModelService modelService,
                             OutboundEndpointValidator endpointValidator,
                             SsrfSafeTransport transport,
                             CompletionProperties completionProperties) {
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
        this.endpointValidator = endpointValidator;
        this.transport = transport;
        this.completionProperties = completionProperties;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(completionProperties.defaultConnectTimeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        log.info("CompletionService initialized with {} adapter(s): {}",
                adapters.size(), adapters.keySet());
    }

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
                modelRepository, null, null, null, null,
                HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(5))
                        .followRedirects(HttpClient.Redirect.NEVER)
                        .build());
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
        this(catalogueService, router, adapterList, authenticator,
                pipeline, orchestrator, agentOrchestrator, agentConfig,
                modelRepository, null, null, null, null, httpClient);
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
                      ModelService modelService,
                      OutboundEndpointValidator endpointValidator,
                      SsrfSafeTransport transport,
                      CompletionProperties completionProperties,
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
        this.modelService = modelService;
        this.endpointValidator = endpointValidator;
        this.transport = transport;
        this.completionProperties = completionProperties != null
                ? completionProperties : new CompletionProperties(0, 0, 0, 0, 0);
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

        ChatCompletionRequest tracked = resolved;
        var trace = new ResponseProvenance();
        var meta = resolved.metadata();
        if (meta != null) {
            tracked = new ChatCompletionRequest(resolved.modelIdentifier(), resolved.messages(), resolved.streaming(),
                    resolved.samplingParameters(), resolved.maxOutputTokens(), resolved.tools(), resolved.responseFormat(),
                    resolved.thinkingBudget(), resolved.routingHints(), new RequestMetadata(meta.userId(), meta.projectId(),
                    meta.correlationId(), meta.role(), meta.capabilities(), trace), resolved.auxiliaryFields());
        }
        ChatCompletionRequest prepared =
                pipeline.applyPreDispatch(tracked, route);
        if (prepared.responseFormat() != null) {
            prepared.responseFormat().requireSupport(prepared, adapter.providerType());
        }

        log.info("Dispatching completion (model={}, provider={}, connection={})",
                prepared.modelIdentifier(),
                route.connection().providerType(),
                route.connection().connectionIndex());

        ToolDispatchContext toolContext =
                buildToolContext(route, prepared);

        boolean agentMode = isAgentMode(resolved) && agentConfig.isEnabled();

        var evidence = new DispatchedDocumentEvidence();
        Flux<StreamEvent> raw = agentMode
                ? agentOrchestrator.execute(
                        prepared, route, adapter, toolContext, (next, nextRoute, nextAdapter) -> dispatch(next, nextRoute, nextAdapter, evidence, toolContext.dispatchedFacts()))
                : orchestrator.execute(
                        prepared, route, adapter, toolContext, (next, nextRoute, nextAdapter) -> dispatch(next, nextRoute, nextAdapter, evidence, toolContext.dispatchedFacts()));

        var provenance = toolContext.dispatchedFacts().provenance();
        return pipeline.wrapStream(raw).concatMapIterable(event -> {
            if (event instanceof StreamEvent.FinishEvent || event instanceof StreamEvent.ToolResultEvent) {
                var snapshot = provenance.snapshot();
                if (snapshot != null) return java.util.List.of(new StreamEvent.ProvenanceEvent(snapshot), event);
            }
            return java.util.List.of(event);
        }).filter(ResponseProvenance.changedEvidence());
    }

    Flux<StreamEvent> dispatch(ChatCompletionRequest request,
                               ProviderRoute route,
                               LlmAdapter adapter) {
        return dispatch(request, route, adapter, new DispatchedDocumentEvidence(), new ToolDispatchContext.DispatchedFacts());
    }

    private Flux<StreamEvent> dispatch(ChatCompletionRequest request, ProviderRoute route,
                                       LlmAdapter adapter, DispatchedDocumentEvidence evidence,
                                       ToolDispatchContext.DispatchedFacts facts) {
        // Capture authoritative tenant/MDC/security context on the calling
        // thread before the Reactor scheduler switch. The snapshot is
        // installed inside the callable so that pipeline validation,
        // credential lookup and MDC logging run with the correct identity.
        AsyncContextSnapshot snapshot = AsyncContextSnapshot.capture();
        return Flux.defer(() -> {
            var responseOwner = reactor.core.Disposables.swap();
            var exchange = reactor.core.Disposables.swap();
            ConnectionTimeouts overrides = route.connection().timeouts();
            Duration readTimeout = timeout(overrides == null ? null : overrides.readSeconds(),
                    completionProperties.defaultReadTimeoutSeconds());
            Duration idle = timeout(overrides == null ? null : overrides.streamSeconds(), readTimeout.toSeconds());
            Duration connect = timeout(overrides == null ? null : overrides.connectSeconds(),
                    completionProperties.defaultConnectTimeoutSeconds());
            var watchdog = new ProviderActivity(readTimeout, idle);
            var received = new java.util.concurrent.atomic.AtomicReference<HttpResponse<?>>();
            return Mono.fromCallable(snapshot.wrap(() -> {
            try {
                ChatCompletionRequest validated = pipeline.validateFinalRequest(evidence.exclude(request), route);
                if (validated == null) {
                    throw new IllegalStateException("Final context validation returned null");
                }
                validated = evidence.admit(request, validated);
                java.util.Set<String> validatedTools = validated.tools() == null
                        ? java.util.Set.of()
                        : validated.tools().stream()
                                .map(ToolDefinition::name)
                                .collect(java.util.stream.Collectors.toUnmodifiableSet());
                // Emit validated aux and (on first dispatch) the memory event
                // from post-validation state, not pre-validation assembly metadata
                List<StreamEvent> preamble = new ArrayList<>();
                preamble.add(new StreamEvent.ValidatedToolsEvent(validatedTools));
                preamble.add(new StreamEvent.ValidatedAuxEvent(validated));
                // Memory event on first dispatch only (no TOOL messages = first turn)
                boolean firstDispatch = request.messages().stream()
                        .noneMatch(m -> m.role() == LlmRole.TOOL);
                if (firstDispatch && validated.auxiliaryFields() != null) {
                    String memCount = validated.auxiliaryFields().get(
                            "nyravio.memory_facts_count");
                    if (memCount != null) {
                        try {
                            int count = Integer.parseInt(memCount);
                            if (count > 0) {
                                preamble.add(new StreamEvent.MemoryEvent(
                                        StreamEvent.MemoryEvent.MemoryEventType.RECALLED,
                                        count, null));
                            }
                        } catch (NumberFormatException ignored) { }
                    }
                }
                String body;
                try {
                    body = adapter.translateRequest(validated, route);
                } catch (IllegalArgumentException invalidPayload) {
                    return Flux.just(StreamEvent.FinishEvent.failed(StreamEvent.Failure.INVALID_INPUT));
                }
                String endpoint = adapter.resolveEndpoint(route, validated);
                String url = route.connection().endpoint(endpoint);

                // Defence in depth: re-validate the provider URL at request
                // time. Admin-configured URLs are validated on save, but DNS
                // records may change between configuration and use.
                // LOCAL providers (Ollama, etc.) may use private-network addresses.
                boolean allowPrivate =
                        route.connection().providerType() == ProviderType.LOCAL;
                if (endpointValidator != null) {
                    endpointValidator.validate(url, allowPrivate);
                }

                HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                        .uri(URI.create(url))
                        .timeout(readTimeout)
                        .POST(HttpRequest.BodyPublishers.ofString(body))
                        .header("Content-Type", "application/json")
                        .header("Accept", "text/event-stream");

                adapter.defaultHeaders().forEach(requestBuilder::header);

                authenticator.apply(requestBuilder, route.connection(),
                        route.tenantId(), route.correlationId());

                applyCustomHeaders(requestBuilder, route.connection());

                if (Thread.currentThread().isInterrupted()) {
                    throw new java.util.concurrent.CancellationException("Provider dispatch cancelled");
                }
                HttpResponse<InputStream> response;
                if (transport != null) {
                    response = transport.send(
                            requestBuilder.build(), connect,
                            readTimeout.compareTo(idle) >= 0 ? readTimeout : idle, allowPrivate,
                            abort -> exchange.update(abort::run));
                } else {
                    response = httpClient.send(
                            requestBuilder.build(),
                            HttpResponse.BodyHandlers.ofInputStream());
                }

                responseOwner.update(() -> closeQuietly(response.body()));
                if (Thread.currentThread().isInterrupted() || responseOwner.isDisposed()) {
                    throw new java.util.concurrent.CancellationException("Provider dispatch cancelled");
                }
                if (response.statusCode() >= 400) {
                    // Never write provider error bodies to logs or SSE.
                    // A provider may echo confidential prompts or credentials.
                    try (InputStream rejectedBody = response.body()) {
                        ProviderDiagnostics.record(route, validated, response, "http",
                                ProviderDiagnostics.rejection(response.statusCode(), rejectedBody));
                    }
                    return Flux.just(new StreamEvent.FinishEvent(
                            FinishReason.ERROR, ProviderDiagnostics.message(
                                    response.statusCode())));
                }

                received.set(response);
                evidence.record(validated);
                facts.record(validated);
                facts.provenance().accepted(validated, facts.versions().size());
                var snapshotEvent = facts.provenance().snapshot();
                if (snapshotEvent != null) preamble.add(new StreamEvent.ProvenanceEvent(snapshotEvent));
                InputStream responseBody = BoundedBodyHandler.bounded(
                        response.body(), completionProperties.maxStreamingResponseBytes());
                Flux<StreamEvent> stream = LlmAdapter.normalizeTurn(adapter.translateStream(route, responseBody));
                if (documentCitations != null && validated.metadata() != null) {
                    stream = evidence.validateCitations(stream, route.tenantId(), validated.metadata(), documentCitations);
                }
                return Flux.concat(Flux.fromIterable(preamble),
                        stream.doFinally(signal -> closeQuietly(responseBody)));
            } catch (java.util.concurrent.CancellationException e) {
                throw e;
            } catch (PromptPipeline.BudgetExceeded exceeded) {
                return Flux.just(StreamEvent.FinishEvent.failed(StreamEvent.Failure.CONTEXT_LIMIT));
            } catch (IllegalStateException e) {
                log.error("Pipeline validation failed during dispatch for {} connection {}",
                        route.connection().providerType(),
                        route.connection().connectionIndex());
                return Flux.just(new StreamEvent.FinishEvent(
                        FinishReason.ERROR,
                        "A required pipeline stage failed"));
            } catch (IllegalArgumentException e) {
                // Outbound endpoint validation failure — SSRF protection.
                log.warn("Outbound endpoint blocked for {} connection {}",
                        route.connection().providerType(),
                        route.connection().connectionIndex());
                return Flux.just(new StreamEvent.FinishEvent(
                        FinishReason.ERROR,
                        "Provider endpoint is not reachable"));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new java.util.concurrent.CancellationException("Provider dispatch interrupted");
            } catch (java.net.http.HttpTimeoutException | java.net.SocketTimeoutException timeout) {
                return Flux.just(new StreamEvent.FinishEvent(FinishReason.ERROR, watchdog.message()));
            } catch (IOException e) {
                log.warn("Provider dispatch failed for {} connection {}",
                        route.connection().providerType(),
                        route.connection().connectionIndex());
                return Flux.just(StreamEvent.FinishEvent.failed(StreamEvent.Failure.PROVIDER_UNAVAILABLE));
            }
        })).<StreamEvent>flatMapMany(flux -> flux)
                .subscribeOn(Schedulers.boundedElastic())
                // Abort before the adapter closes its stream. A graceful HC5
                // entity close can drain a chunked body awaiting the next token.
                .doOnCancel(exchange::dispose)
                .onErrorResume(java.net.SocketTimeoutException.class, ignored -> Flux.just(
                        new StreamEvent.FinishEvent(FinishReason.ERROR, watchdog.message())))
                .timeout(watchdog.remaining(), watchdog::after, Flux.defer(() -> Flux.just(
                        new StreamEvent.FinishEvent(FinishReason.ERROR, watchdog.message()))))
                .doOnNext(event -> {
                    if (event instanceof StreamEvent.FinishEvent end && end.reason() == FinishReason.ERROR) {
                        String detail = end.errorDetail();
                        if (!ProviderDiagnostics.isHttpMessage(detail)) {
                            ProviderDiagnostics.record(route, request, received.get(),
                                    received.get() == null ? "dispatch" : "stream", ProviderDiagnostics.category(end));
                        }
                    }
                })
                .filter(event -> !(event instanceof StreamEvent.ProviderProgress))
                .doFinally(signal -> responseOwner.dispose());
        });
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
        boolean hasCatalogue = modelRepository.existsByTenantId(tenantId);
        if (!hasCatalogue) {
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
            model = modelService.getModelByBaseModelId(
                    tenantId, modelId, principal.userId(), role);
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
        safeAux.remove(DispatchedDocumentEvidence.RESULT_BUDGET_EXHAUSTED);
        safeAux.put(PipelineRequestKeys.RESOLVED_MODEL_ID, model.getId());
        safeAux.remove(PipelineRequestKeys.MODEL_OUTPUT_LIMIT);
        if (model.getMaxOutputTokens() != null && model.getMaxOutputTokens() > 0) {
            safeAux.put(PipelineRequestKeys.MODEL_OUTPUT_LIMIT, model.getMaxOutputTokens().toString());
        }
        var flags = ModelCapability.parse(model.getCapabilities());
        safeAux.put(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS,
                Boolean.toString(ModelCapability.allowsTools(flags)));
        safeAux.put(PipelineRequestKeys.MODEL_PROMPT, java.util.Objects.toString(ai.evacortex.nyravio.model.PromptProfile.resolve(model), ""));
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
                principal.withCapabilities(flags),
                java.util.Map.copyOf(safeAux));
    }

    private static ChatCompletionRequest withoutUntrustedRouting(
            ChatCompletionRequest request) {
        var aux = request.auxiliaryFields();
        if (aux != null && (aux.containsKey(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS)
                || aux.containsKey(PipelineRequestKeys.RESOLVED_MODEL_ID)
                || aux.containsKey(PipelineRequestKeys.MODEL_OUTPUT_LIMIT)
                || aux.containsKey(PipelineRequestKeys.MODEL_PROMPT)
                || aux.containsKey(DocumentEvidence.REJECTED_AUX_KEY)
                || aux.containsKey(DispatchedDocumentEvidence.RESULT_BUDGET_EXHAUSTED))) {
            aux = new java.util.HashMap<>(aux);
            aux.remove(PipelineRequestKeys.MODEL_SUPPORTS_TOOLS);
            aux.remove(PipelineRequestKeys.RESOLVED_MODEL_ID);
            aux.remove(PipelineRequestKeys.MODEL_OUTPUT_LIMIT);
            aux.remove(PipelineRequestKeys.MODEL_PROMPT);
            aux.remove(DocumentEvidence.REJECTED_AUX_KEY);
            aux.remove(DispatchedDocumentEvidence.RESULT_BUDGET_EXHAUSTED);
        }
        if (request.routingHints() == null && aux == request.auxiliaryFields() && request.capabilities().isEmpty()) {
            return request;
        }
        return new ChatCompletionRequest(
                request.modelIdentifier(), request.messages(), request.streaming(),
                request.samplingParameters(), request.maxOutputTokens(),
                request.tools(), request.responseFormat(),
                request.thinkingBudget(), null, request.metadata() == null ? null
                        : request.metadata().withCapabilities(java.util.Set.of()), aux);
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
        String userId = meta != null ? meta.userId() : null;
        if (userId == null || userId.isBlank()) {
            throw new IllegalStateException(
                    "User identity is required for tool dispatch");
        }
        String chatId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("chat_id") : null;
        String preparedMessageId = request.auxiliaryFields() != null
                ? request.auxiliaryFields().get("nyravio.prepared_user_message_id")
                : null;
        Integer preparedMessageRevision = null;
        if (request.auxiliaryFields() != null
                && request.auxiliaryFields().containsKey(
                        "nyravio.prepared_user_message_revision")) {
            try {
                preparedMessageRevision = Integer.parseInt(
                        request.auxiliaryFields().get(
                                "nyravio.prepared_user_message_revision"));
            } catch (NumberFormatException ignored) {
                // Malformed revision — leave null; grounding will not enforce
            }
        }
        return new ToolDispatchContext(
                route.tenantId(),
                userId,
                meta.projectId(),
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
                        : route.correlationId(),
                preparedMessageId,
                preparedMessageRevision,
                request.auxiliaryFields() == null ? null : request.auxiliaryFields().get(PipelineRequestKeys.RESOLVED_MODEL_ID),
                new ToolDispatchContext.DispatchedFacts(meta.provenance() == null ? new ResponseProvenance() : meta.provenance()));
    }

    /** Headers that custom provider configuration must never override. */
    private static final java.util.Set<String> BLOCKED_CUSTOM_HEADERS = java.util.Set.of(
            "authorization", "proxy-authorization", "host",
            "content-type", "content-length", "accept",
            "connection", "transfer-encoding", "te", "upgrade");

    static void applyCustomHeaders(HttpRequest.Builder builder,
                                    ProviderConnection connection) {
        Map<String, String> customHeaders = connection.customHeaders();
        if (customHeaders != null) {
            customHeaders.forEach((name, value) -> {
                if (BLOCKED_CUSTOM_HEADERS.contains(name.toLowerCase(java.util.Locale.ROOT))
                        || ((name.equalsIgnoreCase("x-api-key") || name.equalsIgnoreCase("x-goog-api-key"))
                        && connection.authStrategy() != AuthStrategy.NONE)) {
                    log.warn("Blocked custom header override attempt: {}", name);
                } else {
                    builder.header(name, value);
                }
            });
        }
    }

    private static Duration timeout(Long seconds, long fallback) {
        return Duration.ofSeconds(seconds != null && seconds > 0 ? seconds : fallback);
    }

    // One clock per provider turn. Validation metadata and empty deltas
    // neither start the streaming phase nor buy more time for a stalled peer.
    private static final class ProviderActivity {
        private final Duration idle;
        private final reactor.core.scheduler.Scheduler clock = Schedulers.parallel();
        private long deadline;
        private volatile boolean started;

        ProviderActivity(Duration first, Duration idle) {
            this.idle = idle;
            deadline = now() + first.toMillis();
        }

        private long now() {
            return clock.now(java.util.concurrent.TimeUnit.MILLISECONDS);
        }

        Mono<Long> remaining() {
            return Mono.delay(Duration.ofMillis(Math.max(0, deadline - now())), clock);
        }

        Mono<Long> after(StreamEvent event) {
            boolean progress = switch (event) {
                case StreamEvent.ContentDelta delta -> present(delta.text());
                case StreamEvent.ProviderProgress ignored -> true;
                case StreamEvent.ThinkingDelta delta -> present(delta.text());
                case StreamEvent.ToolCallDelta delta -> present(delta.argumentFragment())
                        || present(delta.name()) || present(delta.toolCallId());
                default -> false;
            };
            if (progress) {
                started = true;
                deadline = now() + idle.toMillis();
            }
            return remaining();
        }

        private static boolean present(String text) {
            return text != null && !text.isEmpty();
        }

        String message() {
            return started ? "Provider stream idle timeout" : "Provider first response timed out";
        }
    }

    private static void closeQuietly(InputStream stream) {
        if (stream != null) {
            try {
                stream.close();
            } catch (IOException ignored) {
                // Best-effort cleanup — stream may already be closed
            }
        }
    }

}

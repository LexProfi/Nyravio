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

import ai.evacortex.nyravio.corpus.AttachmentContextResolver;
import ai.evacortex.nyravio.error.CorrelationFilter;
import ai.evacortex.nyravio.llm.StreamEvent.Failure;
import ai.evacortex.nyravio.error.NyravioException;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.project.ProjectAccessPolicy;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.model.ModelNotFoundException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import reactor.core.publisher.SignalType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

@RestController
public class CompletionController implements ai.evacortex.nyravio.common.SseTransport {

    private static final Logger log = LoggerFactory.getLogger(CompletionController.class);

    private final CompletionService completionService;
    private final SseEventSerializer serializer;
    private final SseProperties sseProperties;
    private final ChatCompletionHandler chatCompletionHandler;
    private final ThreadService threadService;
    private final ProjectAccessPolicy projectAccessPolicy;
    private final ManagedConversationHistoryService managedHistory;
    private final AttachmentContextResolver attachments;

    public CompletionController(CompletionService completionService,
                                SseEventSerializer serializer,
                                SseProperties sseProperties,
                                ChatCompletionHandler chatCompletionHandler,
                                ThreadService threadService,
                                ProjectAccessPolicy projectAccessPolicy,
                                ManagedConversationHistoryService managedHistory,
                                AttachmentContextResolver attachments) {
        this.completionService = completionService;
        this.serializer = serializer;
        this.sseProperties = sseProperties;
        this.chatCompletionHandler = chatCompletionHandler;
        this.threadService = threadService;
        this.projectAccessPolicy = projectAccessPolicy;
        this.managedHistory = managedHistory;
        this.attachments = attachments;
    }

    public record PartialAnswer(String threadId, String text, String receipt) {
        @Override public String toString() { return "Partial answer [redacted]"; }
    }

    @PostMapping("/api/chat/turns/{requestId}/partial")
    public ResponseEntity<Void> keepPartial(@PathVariable String requestId, @RequestBody PartialAnswer answer,
                                             HttpServletRequest request) {
        var claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();
        return managedHistory.keepPartial(requestId, answer.threadId(), claims.tenantId(), claims.subject(),
                answer.text(), answer.receipt()) ? ResponseEntity.noContent().build() : ResponseEntity.status(409).build();
    }

    /**
     * Explicit cancellation is idempotent and owner-scoped. The reply is sent
     * only AFTER the managed conversation rollback transaction commits.
     * It provides a reliable frontend reconciliation boundary after SSE abort.
     */
    @PostMapping("/api/chat/turns/{requestId}/cancel")
    public ResponseEntity<?> cancelTurn(@PathVariable String requestId,
                                           HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(401).build();
        }
        if ("settle-turn".equals(request.getHeader("Prefer"))) {
            return switch (managedHistory.settleTurn(requestId, claims.tenantId(), claims.subject())) {
                case STOPPED -> ResponseEntity.noContent().build();
                case COMPLETED -> ResponseEntity.ok(java.util.Map.of("status", "completed"));
                case UNCONFIRMED -> ResponseEntity.status(409).build();
            };
        }
        if (!managedHistory.cancelTurn(
                requestId, claims.tenantId(), claims.subject())) {
            // Not admitted yet, already committed, or not owned by caller.
            // Do not claim an unconfirmed rollback.
            return ResponseEntity.status(409).build();
        }
        return ResponseEntity.noContent().build();
    }

    @PostMapping(
            value = {
                    "/api/v1/chat/completions",
                    "/api/chat/completions",
                    "/v1/chat/completions",
                    "/chat/completions"
            },
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public Flux<ServerSentEvent<String>> complete(
            @Valid @RequestBody SseCompletionRequest body,
            HttpServletRequest request) {

        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return errorStream("Unauthorized");
        }

        if (body.model() == null || body.model().isBlank()) {
            return errorStream("Model identifier is required", Failure.INVALID_INPUT);
        }

        if (body.messages() == null || body.messages().isEmpty()) {
            return errorStream("Messages list is required", Failure.INVALID_INPUT);
        }

        if (body.messages().stream().anyMatch(m -> m == null || m.role() == null || m.role().isBlank())
                || body.maxTokens() != null && body.maxTokens() <= 0) {
            return errorStream("Invalid completion input", Failure.INVALID_INPUT);
        }
        if (body.messages().stream().anyMatch(m -> m.toolCalls() != null || m.toolCallId() != null
                || "tool".equalsIgnoreCase(m.role()))) {
            var supplied = body.messages().stream().map(this::mapMessage).toList();
            if (!ToolCallIntegrity.sanitize(supplied).equals(supplied)) {
                return errorStream("Tool calls and results must form complete pairs", Failure.INVALID_TOOL_SEQUENCE);
            }
        }

        String correlationId = (String) request.getAttribute(
                CorrelationFilter.ATTRIBUTE);
        String completionId = UUID.randomUUID().toString();
        long createdAt = Instant.now().getEpochSecond();

        Flux<StreamEvent> events;
        var receipt = new java.util.concurrent.atomic.AtomicReference<PartialReceipt>();
        ChatCompletionRequest internalRequest = null;
        try {
            var format = ResponseFormatConstraint.fromInput(body.responseFormat());
            internalRequest = mapRequest(body, claims, correlationId, format, receipt);
            events = completionService.complete(internalRequest);
        } catch (ResponseFormatConstraint.InvalidFormat invalid) {
            if (internalRequest != null) failPreparedTurn(internalRequest, claims);
            return errorStream(invalid.getMessage(), Failure.INVALID_INPUT);
        } catch (PromptPipeline.BudgetExceeded exceeded) {
            if (internalRequest != null) failPreparedTurn(internalRequest, claims);
            return errorStream("Required content exceeds the context window", Failure.CONTEXT_LIMIT);
        } catch (ManagedConversationHistoryService.HistoryChanged changed) {
            return errorStream("Conversation changed. Reload the conversation before retrying.", Failure.HISTORY_CHANGED);
        } catch (IllegalArgumentException invalid) {
            if (internalRequest != null) failPreparedTurn(internalRequest, claims);
            if (internalRequest == null && body.chatId() != null) {
                return errorStream("Invalid conversation history or turn parameters", Failure.INVALID_HISTORY);
            }
            return errorStream("Invalid completion input", Failure.INVALID_INPUT);
        } catch (NyravioException e) {
            if (internalRequest != null) failPreparedTurn(internalRequest, claims);
            log.warn("Completion request rejected [correlationId={}]",
                    correlationId);
            String safeDetail = e instanceof ModelNotFoundException
                    ? "Requested model unavailable"
                    : e instanceof NoProviderConfiguredException
                            ? "No configured model provider"
                            : "Completion request rejected";
            return errorStream(safeDetail, e instanceof NoProviderConfiguredException
                    || e instanceof ProviderUnavailableException || e instanceof NoAdapterConfiguredException
                    ? Failure.PROVIDER_UNAVAILABLE : Failure.INVALID_INPUT);
        } catch (Exception e) {
            if (internalRequest != null) failPreparedTurn(internalRequest, claims);
            log.error("Unexpected completion error [correlationId={}]",
                    correlationId);
            // Do not expose internal database, provider or credential details
            // through the public SSE endpoint. Correlate with server logs.
            return errorStream("Completion failed. Reference: " + correlationId, Failure.INTERNAL);
        }

        var accumulator = new ResponseAccumulator(serializer.capacity());
        try {
            // Attach before artifact detection, which subscribes to its input independently.
            if (receipt.get() != null) {
                events = events.contextWrite(context -> context.put(StreamEvent.UsageProgress.class, -1)
                        .put(ResponseAccumulator.class, accumulator));
            }
            events = chatCompletionHandler.wrapWithPersistence(
                    events, internalRequest,
                    claims.tenantId(), claims.subject(), accumulator);
        } catch (RuntimeException e) {
            // Handler construction happens after the managed request has been
            // reserved. Failing here must not strand the conversation lock.
            failPreparedTurn(internalRequest, claims);
            log.error("Unable to initialize managed stream [correlationId={}]",
                    correlationId, e);
            return errorStream("Could not initialize response stream");
        }

        String managedRequestId = internalRequest.auxiliaryFields() == null
                ? null : internalRequest.auxiliaryFields().get("nyravio.request_id");
        if (managedRequestId != null) {
            AtomicBoolean providerFailed = new AtomicBoolean(false);
            AtomicBoolean terminalFinishReceived = new AtomicBoolean(false);
            var finishContext = ai.evacortex.nyravio.common.AsyncContextSnapshot.captureRequiringTenant();
            var lastProof = new java.util.concurrent.atomic.AtomicReference<ResponseProvenance.Snapshot>();
            AtomicBoolean finalized = new AtomicBoolean();
            java.util.function.Consumer<Boolean> finalizeTurn = success -> {
                if (finalized.compareAndSet(false, true)) {
                    finishContext.wrap(() -> {
                        managedHistory.finishTurn(managedRequestId, claims.tenantId(), claims.subject(), success);
                    }).run();
                }
            };
            events = events
                    .doFirst(() -> {
                        if (receipt.get() != null) managedHistory.trackUsage(managedRequestId,
                                claims.tenantId(), claims.subject(), accumulator);
                    })
                    .doOnNext(e -> {
                        // Commit changed evidence before exposing its prefix. Both explicit Stop and
                        // disconnect can then seal the same row without a post-FAILED write.
                        boolean changed = e instanceof StreamEvent.ProvenanceEvent proof
                                && !proof.snapshot().equals(lastProof.getAndSet(proof.snapshot()));
                        if (receipt.get() != null && (changed || e instanceof StreamEvent.UsageReport
                                || e instanceof StreamEvent.UsageProgress update && update.newDimension())) {
                            var snapshot = lastProof.get() != null ? lastProof.get() : new ResponseProvenance.Snapshot(
                                    new ResponseProvenance.Summary(List.of(), List.of(), List.of(), false),
                                    new ResponseProvenance.References(null, List.of(), List.of(), List.of()));
                            var checkpoint = accumulator.withUsage(receipt.get().checkpoint(snapshot), true);
                            finishContext.wrap(() -> managedHistory.checkpointProvenance(managedRequestId,
                                    claims.tenantId(), claims.subject(), checkpoint)).run();
                        }
                        if (e instanceof StreamEvent.FinishEvent finish) {
                            if (finish.reason() != FinishReason.TOOL_CALL) {
                                terminalFinishReceived.set(true);
                            }
                            if (finish.reason() == FinishReason.LENGTH
                                    || finish.reason() == FinishReason.ERROR
                                    || finish.reason() == FinishReason.LIMIT_REACHED
                                    || finish.reason() == FinishReason.CONTENT_FILTER) {
                                providerFailed.set(true);
                            }
                        }
                    })
                    // A silent EOF is not a valid successful completion. Emit
                    // an SSE error instead of [DONE] for a response that was
                    // deliberately not committed to the managed transcript.
                    .concatWith(Flux.defer(() -> terminalFinishReceived.get()
                            ? Flux.<StreamEvent>empty()
                            : Flux.<StreamEvent>error(new IllegalStateException(
                                    "Provider stream ended without a final completion status"))))
                    .transform(source -> ExecutionControl.untilCancelled(source, managedHistory.cancellationSignal(
                            managedRequestId, claims.tenantId(), claims.subject(),
                            Duration.ofSeconds(sseProperties.keepAliveIntervalSeconds()))))
                    .doOnComplete(() -> finalizeTurn.accept(terminalFinishReceived.get() && !providerFailed.get()))
                    .doOnError(e -> finalizeTurn.accept(false))
                    .doFinally(signal -> {
                        try {
                            if (signal == SignalType.CANCEL) finalizeTurn.accept(false);
                        } finally {
                            if (receipt.get() != null) managedHistory.releaseUsage(managedRequestId,
                                    claims.tenantId(), claims.subject(), accumulator);
                        }
                    });
        }

        // A provider STOP is provisional until the assistant transaction commits.
        var pendingStop = new java.util.concurrent.atomic.AtomicReference<StreamEvent.FinishEvent>();
        Flux<ServerSentEvent<String>> dataEvents = events
                .filter(ResponseProvenance.changedSummary())
                .filter(event -> {
                    if (event instanceof StreamEvent.FinishEvent finish && finish.reason() == FinishReason.STOP) {
                        pendingStop.set(finish);
                        return false;
                    }
                    return true;
                })
                .concatWith(Mono.defer(() -> Mono.justOrEmpty(pendingStop.get())))
                .mapNotNull(event -> {
                    String json = event instanceof StreamEvent.ContentDelta delta && receipt.get() != null
                            ? serializer.serializeContentDelta(delta, completionId, body.model(), createdAt,
                                    receipt.get().append(delta.text()))
                            : serializer.serialize(event, completionId, body.model(), createdAt);
                    return json != null ? sseData(json) : null;
                })
                .concatWith(Mono.just(sseData("[DONE]")))
                .onErrorResume(e -> {
                    log.warn("Completion failed [correlationId={}, type={}]", correlationId, e.getClass().getSimpleName());
                    if (e instanceof ai.evacortex.nyravio.artifact.ArtifactDetectionOperator.InvalidMarkup) {
                        return errorStream("Invalid Canvas markup. The response was not saved.", Failure.INCOMPLETE_ARTIFACT);
                    }
                    if (e instanceof ai.evacortex.nyravio.artifact.ArtifactService.RevisionConflict) {
                        return errorStream("Canvas revision not saved. The source is incomplete, historical, "
                                + "incompatible or changed. Reopen the latest version and retry.", Failure.HISTORY_CHANGED);
                    }
                    String detail = e instanceof ChatCompletionHandler.EmptyResponse
                            ? "The provider returned an empty response. Please retry."
                            : "Stream interrupted";
                    return Flux.just(
                            sseData(serializer.serializeError(detail)),
                            sseData("[DONE]"));
                });

        Flux<ServerSentEvent<String>> keepAlive = Flux.interval(
                        Duration.ofSeconds(sseProperties.keepAliveIntervalSeconds()),
                        Duration.ofSeconds(sseProperties.keepAliveIntervalSeconds()))
                .map(i -> ServerSentEvent.<String>builder()
                        .comment("ping").build());

        // Flux.timeout(Duration) measures the gap BETWEEN emissions. The ping
        // stream emits more frequently than that gap, so the old timeout
        // could never stop a hung provider/tool approval. The absolute cap
        // cancels the upstream managed request even while keep-alives flow.
        Duration maximumStreamAge = Duration.ofMinutes(
                sseProperties.streamTimeoutMinutes());
        AtomicBoolean normallyCompleted = new AtomicBoolean(false);
        return Flux.merge(dataEvents, keepAlive)
                .takeUntil(sse -> {
                    boolean done = "[DONE]".equals(sse.data());
                    if (done) normallyCompleted.set(true);
                    return done;
                })
                .take(maximumStreamAge)
                // The absolute cap cancels upstream (including an active
                // managed generation), then explicitly informs the client.
                .concatWith(Flux.defer(() -> normallyCompleted.get()
                        ? Flux.empty()
                        : Flux.just(
                                sseData(serializer.serializeError(
                                        "Response exceeded the maximum stream duration")),
                                sseData("[DONE]"))));
    }

    private void failPreparedTurn(ChatCompletionRequest request, TokenClaims claims) {
        String id = request.auxiliaryFields() == null ? null
                : request.auxiliaryFields().get("nyravio.request_id");
        if (id != null) {
            managedHistory.finishTurn(id, claims.tenantId(), claims.subject(), false);
        }
    }

    private Flux<ServerSentEvent<String>> errorStream(String message) {
        return errorStream(message, null);
    }

    private Flux<ServerSentEvent<String>> errorStream(String message, Failure failure) {
        return Flux.just(
                sseData(serializer.serializeError(message, failure)),
                sseData("[DONE]"));
    }

    private ServerSentEvent<String> sseData(String data) {
        return ServerSentEvent.<String>builder().data(data).build();
    }

    private ChatCompletionRequest mapRequest(SseCompletionRequest body,
                                             TokenClaims claims,
                                             String correlationId,
                                             ResponseFormatConstraint format,
                                             java.util.concurrent.atomic.AtomicReference<PartialReceipt> receipt) {
        boolean managed = body.auxiliaryFields() != null
                && "true".equals(body.auxiliaryFields().get("managed_history"));
        boolean verifiedLegacy = !managed
                && body.chatId() != null && !body.chatId().isBlank();
        // Project permissions must be checked BEFORE any managed turn writes.
        String verifiedProjectId = null;
        String verifiedThreadPrompt = null;
        String promptComponent = body.auxiliaryFields() == null ? null : body.auxiliaryFields().get(
                PromptLibraryInput.KEY);
        PromptLibraryInput.validate(promptComponent);
        boolean first = managed && "true".equals(body.auxiliaryFields().get("create_thread"));
        if (first) {
            verifiedProjectId = body.auxiliaryFields().get("new_project_id");
            if (verifiedProjectId != null && verifiedProjectId.isBlank()) verifiedProjectId = null;
            if (body.auxiliaryFields().containsKey("branch_action")
                    || body.auxiliaryFields().containsKey("branch_target_id")
                    || body.auxiliaryFields().containsKey("expected_head_id")) {
                throw new IllegalArgumentException("New threads cannot select an existing branch");
            }
            verifiedThreadPrompt = "";
        } else if (body.chatId() != null && !body.chatId().isBlank()) {
            var thread = threadService.getThread(
                    body.chatId(), claims.tenantId(), claims.subject());
            verifiedProjectId = thread.getProjectId();
            verifiedThreadPrompt = java.util.Objects.toString(thread.getSystemPromptOverride(), "");
            if (verifiedProjectId != null && !projectAccessPolicy.canAccess(
                    claims.tenantId(), claims.subject(), verifiedProjectId)) {
                throw new ForbiddenOperationException("Not authorized for this project");
            }
        }

        // Extraction and ownership failures must occur before reserving a
        // user turn or altering the active branch.
        List<MessageEntry> sources = body.fileIds() != null && !body.fileIds().isEmpty()
                ? attachments.resolve(claims.tenantId(), claims.subject(), body.fileIds())
                : List.of();

        List<MessageEntry> messages;
        String preparedUserMessageId = null;
        int preparedUserMessageRevision = 0;
        String managedRequestId = null;
        if (managed) {
            if (body.chatId() == null || body.chatId().isBlank()
                    || body.messages().size() != 1
                    || !"user".equalsIgnoreCase(body.messages().getFirst().role())) {
                throw new IllegalArgumentException(
                        "Managed conversations require one user message and a thread ID");
            }
            String newContent = body.messages().getFirst().content();
            if ((newContent == null || newContent.isBlank())
                    && body.fileIds() != null && !body.fileIds().isEmpty()) {
                newContent = "[Attached files]";
            }
            managedRequestId = body.auxiliaryFields().get("request_id");
            String selection = body.auxiliaryFields().get("active_artifact_id");
            var prepared = first
                    ? managedHistory.prepareFirstTurn(body.chatId(), claims.tenantId(), claims.subject(),
                            verifiedProjectId, newContent, managedRequestId, body.fileIds())
                    : selection != null
                    ? managedHistory.prepareTurn(body.chatId(), claims.tenantId(), claims.subject(), newContent,
                            managedRequestId, body.auxiliaryFields().get("branch_action"),
                            body.auxiliaryFields().get("branch_target_id"), body.auxiliaryFields().get("expected_head_id"),
                            body.fileIds(), selection, body.auxiliaryFields().get("active_artifact_version"))
                    : managedHistory.prepareTurn(
                    body.chatId(), claims.tenantId(), claims.subject(), newContent,
                    managedRequestId,
                    body.auxiliaryFields().get("branch_action"),
                    body.auxiliaryFields().get("branch_target_id"),
                    body.auxiliaryFields().get("expected_head_id"),
                    body.fileIds());
            if (format == null) receipt.set(prepared.receipt());
            messages = prepared.messages();
            preparedUserMessageId = prepared.assistantParentId();
            preparedUserMessageRevision = prepared.assistantParentEditCount();
            if (!prepared.restoredFileIds().isEmpty()) {
                // Resolve only server-owned files from the original USER turn.
                // A failed extraction must release the reserved operation.
                try {
                    sources = attachments.resolve(claims.tenantId(),
                            claims.subject(), prepared.restoredFileIds());
                } catch (RuntimeException restoreFailure) {
                    managedHistory.finishTurn(managedRequestId,
                            claims.tenantId(), claims.subject(), false);
                    throw restoreFailure;
                }
            }
        } else if (body.chatId() != null && !body.chatId().isBlank()) {
            // Legacy regeneration can only use a server-verified history prefix.
            // Standalone completions without a chat ID remain stateless.
            messages = managedHistory.forVerifiedLegacyPrefix(
                    body.chatId(), claims.tenantId(), claims.subject(),
                    body.messages().stream().map(this::mapMessage).toList());
        } else {
            messages = ToolCallIntegrity.sanitizeStored(body.messages().stream().map(this::mapMessage).toList());
        }
        // Mapping failures after reservation must release the durable operation.
        // A failed duplicate reservation must NEVER release someone else's operation.
        try {
        if (!sources.isEmpty()) {
            List<MessageEntry> enriched = new ArrayList<>(messages);
            enriched.addAll(Math.max(0, enriched.size() - 1), sources);
            messages = List.copyOf(enriched);
        }

        SamplingParameters sampling = new SamplingParameters(
                body.temperature(), body.topP(),
                null, null, null, null);

        List<ToolDefinition> tools = mapTools(body.tools());

        // Client model_item is presentation metadata, never a provider credential.
        RoutingHints hints = null;

        RequestMetadata metadata = new RequestMetadata(
                claims.subject(), verifiedProjectId, correlationId, claims.role());

        Map<String, String> auxiliaryFields = null;
        if (body.chatId() != null || body.sessionId() != null
                || (body.fileIds() != null && !body.fileIds().isEmpty())
                || (body.auxiliaryFields() != null && !body.auxiliaryFields().isEmpty())) {
            auxiliaryFields = new HashMap<>();
            if (verifiedThreadPrompt != null) {
                auxiliaryFields.put(PipelineRequestKeys.THREAD_PROMPT, verifiedThreadPrompt);
            }
            if (promptComponent != null && !promptComponent.isBlank()) {
                auxiliaryFields.put(PromptLibraryInput.KEY, promptComponent);
            }
            if (verifiedLegacy) {
                // Produced only after verification against the stored transcript.
                auxiliaryFields.put("nyravio.verified_legacy_prefix", "true");
            }
            if (managed) {
                auxiliaryFields.put("nyravio.request_id", managedRequestId);
                auxiliaryFields.put("nyravio.prepared_user_persisted", "true");
                if (preparedUserMessageId != null) {
                    auxiliaryFields.put("nyravio.prepared_user_message_id",
                            preparedUserMessageId);
                    auxiliaryFields.put("nyravio.prepared_user_message_revision",
                            String.valueOf(preparedUserMessageRevision));
                }
            }
            if (body.chatId() != null) {
                auxiliaryFields.put("chat_id", body.chatId());
            }
            if (body.sessionId() != null) {
                auxiliaryFields.put("session_id", body.sessionId());
            }
            if (body.fileIds() != null && !body.fileIds().isEmpty()) {
                List<String> safeIds = body.fileIds().stream()
                        .filter(id -> id != null && !id.isBlank()
                                && !id.contains(","))
                        .toList();
                if (!safeIds.isEmpty()) {
                    auxiliaryFields.put("file_ids",
                            String.join(",", safeIds));
                }
            }
            if (body.auxiliaryFields() != null) {
                for (var entry : body.auxiliaryFields().entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null
                            && !entry.getKey().isBlank()) {
                        String key = entry.getKey();
                        if (key.equals("create_thread") || key.equals("new_project_id")
                                || key.equals("chat_id") || key.equals("file_ids")
                                || key.equals("session_id") || key.equals("project_id")
                                || key.equals("folder_id")
                                || key.equals(PromptLibraryInput.KEY)
                                || key.startsWith("nyravio.")
                                || key.startsWith("reasoning.")) {
                            continue;
                        }
                        auxiliaryFields.putIfAbsent(key, entry.getValue());
                    }
                }
            }
        }

        return new ChatCompletionRequest(
                body.model(), messages, true, sampling,
                body.maxTokens(), tools, format, null,
                hints, metadata, auxiliaryFields);
        } catch (RuntimeException failure) {
            if (managedRequestId != null) {
                managedHistory.finishTurn(managedRequestId, claims.tenantId(),
                        claims.subject(), false);
            }
            throw failure;
        }
    }

    private MessageEntry mapMessage(SseCompletionRequest.SseMessage msg) {
        LlmRole role;
        try {
            role = LlmRole.valueOf(msg.role().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            role = LlmRole.USER;
        }
        // Client-supplied messages must never carry privileged roles.
        // SYSTEM and DEVELOPER are reserved for server-managed content.
        if (role == LlmRole.SYSTEM || role == LlmRole.DEVELOPER) {
            role = LlmRole.USER;
        }
        return new MessageEntry(role, msg.content(),
                msg.toolCallId(), msg.toolCalls());
    }

    private List<ToolDefinition> mapTools(
            List<SseCompletionRequest.SseTool> tools) {
        if (tools == null || tools.isEmpty()) {
            return null;
        }
        return tools.stream()
                .filter(t -> t.function() != null)
                .map(t -> new ToolDefinition(
                        t.function().name(),
                        t.function().description(),
                        t.function().parameters() != null
                                ? t.function().parameters().toString()
                                : null))
                .toList();
    }

    private RoutingHints extractRoutingHints(SseCompletionRequest body) {
        if (body.modelItem() == null) {
            return null;
        }
        var mi = body.modelItem();
        Integer connectionIndex = mi.has("connectionIndex")
                ? mi.get("connectionIndex").asInt() : null;
        ProviderType providerType = null;
        if (mi.has("providerType")) {
            try {
                providerType = ProviderType.valueOf(
                        mi.get("providerType").asString()
                                .toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ignored) {
            }
        }
        boolean localFirst = mi.has("localFirst")
                && mi.get("localFirst").asBoolean();
        boolean supportsStreaming = !mi.has("supportsStreaming")
                || mi.get("supportsStreaming").asBoolean();

        if (connectionIndex == null && providerType == null && !localFirst) {
            return null;
        }
        return new RoutingHints(connectionIndex, providerType,
                localFirst, supportsStreaming);
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

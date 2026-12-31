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

import java.util.Locale;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

@Service
public class SseEventSerializer {

    private static final String OBJECT_TYPE = "chat.completion.chunk";

    /**
     * Allowlist for locally generated error details that are safe to expose
     * over SSE. Arbitrary provider diagnostic strings must never match.
     */
    private static final java.util.Set<String> SAFE_ERROR_DETAIL = java.util.Set.of(
            "Model provider is currently unavailable",
            "Provider endpoint is not reachable", "A required pipeline stage failed");

    private final ObjectMapper objectMapper;

    private final ai.evacortex.nyravio.model.ModelCapacity capacity;

    public SseEventSerializer(ObjectMapper objectMapper) {
        this(objectMapper, null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public SseEventSerializer(ObjectMapper objectMapper, ai.evacortex.nyravio.model.ModelCapacity capacity) {
        this.capacity = capacity;
        this.objectMapper = objectMapper;
    }

    public String serialize(StreamEvent event, String completionId,
                            String model, long createdAt) {
        return switch (event) {
            case StreamEvent.ProvenanceEvent proof -> objectMapper.writeValueAsString(
                    java.util.Map.of("provenance", proof.snapshot().summary()));
            case StreamEvent.ContentDelta delta ->
                    serializeContentDelta(delta, completionId, model, createdAt, null);
            case StreamEvent.ThinkingDelta delta ->
                    serializeThinkingDelta(delta, completionId, model, createdAt);
            case StreamEvent.StatusEvent status ->
                    serializeStatusEvent(status);
            case StreamEvent.ToolCallDelta delta ->
                    serializeToolCallDelta(delta, completionId, model, createdAt);
            case StreamEvent.ToolResultEvent result ->
                    serializeToolResult(result);
            case StreamEvent.CitationEvent citation ->
                    serializeCitation(citation, completionId, model, createdAt);
            case StreamEvent.ArtifactEvent artifact ->
                    serializeArtifact(artifact);
            case StreamEvent.CodeResultEvent codeResult ->
                    serializeCodeResult(codeResult);
            case StreamEvent.UsageReport usage ->
                    serializeUsage(usage, completionId, model, createdAt, "usage");
            case StreamEvent.UsageProgress progress ->
                    serializeUsage(progress.report(), completionId, model, createdAt, "usage_progress");
            case StreamEvent.FinishEvent finish ->
                    serializeFinish(finish, completionId, model, createdAt);
            case StreamEvent.ApprovalRequired approval ->
                    serializeApprovalRequired(approval);
            case StreamEvent.TaskStarted taskStarted ->
                    serializeTaskStarted(taskStarted);
            case StreamEvent.TaskStep taskStep ->
                    serializeTaskStep(taskStep);
            case StreamEvent.TaskStateChange taskStateChange ->
                    serializeTaskStateChange(taskStateChange);
            case StreamEvent.IterationComplete iterComplete ->
                    serializeIterationComplete(iterComplete);
            case StreamEvent.MemoryEvent memoryEvent ->
                    serializeMemoryEvent(memoryEvent);
            case StreamEvent.ProviderProgress ignored -> null;
            case StreamEvent.AgentParentResolved ignored -> null;
            case StreamEvent.ValidatedToolsEvent ignored -> null;
            case StreamEvent.ValidatedAuxEvent validated -> {
                // The envelope echoes the requested model. Only the authorized dispatch
                // can identify the registration used for persistence.
                var request = validated.request();
                String registration = request == null || request.auxiliaryFields() == null
                        ? null : request.auxiliaryFields().get(PipelineRequestKeys.RESOLVED_MODEL_ID);
                if (registration == null || registration.isBlank()) yield null;
                ObjectNode root = chunkEnvelope(completionId, model, createdAt);
                root.put("resolved_model_id", registration);
                String window = request.auxiliaryFields().get(PipelineRequestKeys.DISPATCH_CONTEXT_WINDOW);
                if (window != null && capacity != null) {
                    if (window.isBlank() || Integer.parseInt(window) <= 0) root.putNull("effective_window");
                    else root.put("effective_window", capacity.effectiveWindow(Integer.parseInt(window)));
                }
                root.putArray("choices");
                yield root.toString();
            }
        };
    }

    ai.evacortex.nyravio.model.ModelCapacity capacity() {
        return capacity;
    }

    public String serializeError(String message) {
        return serializeError(message, null);
    }

    String serializeError(String message, StreamEvent.Failure failure) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode error = root.putObject("error");
        error.put("message", message != null ? message : "An unexpected error occurred");
        error.put("type", "provider_error");
        if (failure == null) error.putNull("code");
        else error.put("code", failure.name().toLowerCase(java.util.Locale.ROOT));
        return root.toString();
    }

    String serializeContentDelta(StreamEvent.ContentDelta delta,
                                         String completionId, String model,
                                         long createdAt, String receipt) {
        ObjectNode root = chunkEnvelope(completionId, model, createdAt);
        ObjectNode deltaNode = objectMapper.createObjectNode();
        deltaNode.put("content", delta.text());
        if (receipt != null) deltaNode.put("partial_receipt", receipt);
        addChoice(root, deltaNode, null);
        return root.toString();
    }

    private String serializeThinkingDelta(StreamEvent.ThinkingDelta delta,
                                          String completionId, String model,
                                          long createdAt) {
        ObjectNode root = chunkEnvelope(completionId, model, createdAt);
        ObjectNode deltaNode = objectMapper.createObjectNode();
        deltaNode.put("reasoning_content", delta.text());
        addChoice(root, deltaNode, null);
        return root.toString();
    }

    private String serializeStatusEvent(StreamEvent.StatusEvent status) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode statusNode = root.putObject("status");
        statusNode.put("id", status.operationId());
        statusNode.put("label", status.label());
        if (status.detail() != null) {
            statusNode.put("detail", status.detail());
        }
        statusNode.put("phase",
                status.phase().name().toLowerCase(Locale.ROOT));
        root.putArray("choices");
        return root.toString();
    }

    private String serializeToolCallDelta(StreamEvent.ToolCallDelta delta,
                                          String completionId, String model,
                                          long createdAt) {
        ObjectNode root = chunkEnvelope(completionId, model, createdAt);
        ObjectNode deltaNode = objectMapper.createObjectNode();
        ArrayNode toolCalls = deltaNode.putArray("tool_calls");
        ObjectNode tc = toolCalls.addObject();
        tc.put("index", delta.index());
        if (delta.toolCallId() != null) {
            tc.put("id", delta.toolCallId());
            tc.put("type", "function");
        }
        ObjectNode fn = tc.putObject("function");
        if (delta.name() != null) {
            fn.put("name", delta.name());
        }
        if (delta.argumentFragment() != null) {
            fn.put("arguments", delta.argumentFragment());
        }
        addChoice(root, deltaNode, null);
        return root.toString();
    }

    private String serializeToolResult(StreamEvent.ToolResultEvent result) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode toolResult = root.putObject("tool_result");
        toolResult.put("tool_call_id", result.toolCallId());
        toolResult.put("content", result.content());
        if (result.failed()) toolResult.put("failed", true);
        return root.toString();
    }

    private String serializeCitation(StreamEvent.CitationEvent citation,
                                     String completionId, String model,
                                     long createdAt) {
        ObjectNode root = chunkEnvelope(completionId, model, createdAt);
        ObjectNode deltaNode = objectMapper.createObjectNode();
        ArrayNode citations = deltaNode.putArray("citations");
        ObjectNode cite = citations.addObject();
        cite.put("source_type", citation.sourceType());
        cite.put("label", citation.label());
        cite.put("locator", citation.locator());
        if (citation.excerpt() != null) {
            cite.put("excerpt", citation.excerpt());
        }
        addChoice(root, deltaNode, null);
        return root.toString();
    }

    private String serializeArtifact(StreamEvent.ArtifactEvent artifact) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode art = root.putObject("artifact");
        art.put("id", artifact.artifactId());
        art.put("type", artifact.type());
        if (artifact.title() != null) {
            art.put("title", artifact.title());
        }
        if (artifact.language() != null) {
            art.put("language", artifact.language());
        }
        if (artifact.content() != null) {
            art.put("content_delta", artifact.content());
        }
        if (artifact.versionId() != null) {
            art.put("version", artifact.versionId());
        }
        return root.toString();
    }

    private String serializeCodeResult(StreamEvent.CodeResultEvent codeResult) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode cr = root.putObject("code_result");
        cr.put("stdout", codeResult.stdout());
        cr.put("stderr", codeResult.stderr());
        cr.put("exit_code", codeResult.exitStatus());
        ArrayNode files = cr.putArray("output_files");
        if (codeResult.outputFiles() != null) {
            codeResult.outputFiles().forEach(files::add);
        }
        return root.toString();
    }

    private String serializeUsage(StreamEvent.UsageReport usage,
                                  String completionId, String model,
                                  long createdAt, String field) {
        ObjectNode root = chunkEnvelope(completionId, model, createdAt);
        root.putArray("choices");
        if (usage.callIndex() != null) root.put("usage_call", usage.callIndex());
        ObjectNode usageNode = root.putObject(field);
        if (usage.inputTokens() != null) usageNode.put("prompt_tokens", usage.inputTokens());
        if (usage.outputTokens() != null) usageNode.put("completion_tokens", usage.outputTokens());
        if (usage.reasoningTokens() != null) {
            usageNode.put("reasoning_tokens", usage.reasoningTokens());
        }
        if (usage.cacheReadTokens() != null) {
            usageNode.put("cache_read_tokens", usage.cacheReadTokens());
        }
        if (usage.cacheWriteTokens() != null) {
            usageNode.put("cache_write_tokens", usage.cacheWriteTokens());
        }
        return root.toString();
    }

    private String serializeFinish(StreamEvent.FinishEvent finish,
                                   String completionId, String model,
                                   long createdAt) {
        if (finish.reason() == FinishReason.ERROR) {
            // Provider exceptions can contain internal URLs, tokens and credentials.
            // Only locally generated, bounded messages from ProviderDiagnostics
            // are safe to expose. Arbitrary provider diagnostic strings must never
            // be reflected to the client.
            if (finish.failure() != null) {
                String message = switch (finish.failure()) {
                    case INCOMPLETE_ARTIFACT -> "The artifact was incomplete and was not saved. Please retry.";
                    case STREAM_INTERRUPTED -> "The response stream ended unexpectedly. Please retry.";
                    case CONTEXT_LIMIT -> "Required content exceeds the context window. Shorten the request.";
                    case PROVIDER_UNAVAILABLE -> "Model provider is currently unavailable";
                    default -> "Completion failed";
                };
                return serializeError(message, finish.failure());
            }
            String detail = finish.errorDetail();
            if ("Stream interrupted".equals(detail) || "Invalid or incomplete provider response".equals(detail)) {
                return serializeError("The response stream ended unexpectedly. Please retry.", StreamEvent.Failure.STREAM_INTERRUPTED);
            }
            if ("Provider first response timed out".equals(detail)) {
                return serializeError("Timed out waiting for the model to respond");
            }
            if ("Provider stream idle timeout".equals(detail)) {
                return serializeError("The model stopped sending data and the response timed out");
            }
            if ("Invalid provider tool-call response".equals(detail)) {
                return serializeError("The model returned invalid tool instructions. Check any previous actions before continuing.");
            }
            if (detail != null && (SAFE_ERROR_DETAIL.contains(detail) || ProviderDiagnostics.isHttpMessage(detail))) {
                return serializeError(detail);
            }
            return serializeError("Model provider response failed");
        }
        ObjectNode root = chunkEnvelope(completionId, model, createdAt);
        ObjectNode deltaNode = objectMapper.createObjectNode();
        String reason = switch (finish.reason()) {
            case STOP -> "stop";
            case LENGTH -> "length";
            case TOOL_CALL -> "tool_calls";
            case CONTENT_FILTER -> "content_filter";
            case ERROR -> "error";
            case LIMIT_REACHED -> "limit_reached";
        };
        addChoice(root, deltaNode, reason);
        if (finish.reason() == FinishReason.LIMIT_REACHED
                && finish.errorDetail() != null) {
            String detail = finish.errorDetail();
            // Only locally generated, bounded limit labels are safe to expose.
            // Provider/tool error strings must never be reflected to the client.
            if (detail.matches("Iteration limit reached \\(\\d{1,6}\\)( before tool dispatch)?")) {
                root.put("limit_detail", detail);
            } else if (detail.equals("Execution deadline exceeded") || detail.equals("Tool execution deadline exceeded")) {
                root.put("limit_detail", detail);
            } else if (detail.startsWith("Wall-clock timeout exceeded")) {
                root.put("limit_detail", "Wall-clock timeout exceeded");
            } else {
                root.put("limit_detail", "Response limit reached");
            }
        }
        return root.toString();
    }

    private String serializeApprovalRequired(
            StreamEvent.ApprovalRequired approval) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode node = root.putObject("approval_required");
        node.put("approval_id", approval.approvalId());
        if (approval.expiresAt() != null) {
            node.put("expires_at", approval.expiresAt().toEpochMilli());
            node.put("server_time", System.currentTimeMillis());
        }
        node.put("trust_ceiling", approval.trustCeiling());
        if (approval.toolCallId() != null) node.put("tool_call_id", approval.toolCallId());
        node.put("tool_name", approval.toolName());
        if (approval.toolDescription() != null) {
            node.put("tool_description", approval.toolDescription());
        }
        node.put("arguments", approval.arguments());
        node.put("server_name", approval.serverName());
        node.put("is_personal", approval.isPersonal());
        return root.toString();
    }

    private String serializeTaskStarted(StreamEvent.TaskStarted event) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode task = root.putObject("task");
        task.put("id", event.taskId());
        task.put("state", event.state());
        if (event.mode() != null) {
            task.put("mode", event.mode());
        }
        return root.toString();
    }

    private String serializeTaskStep(StreamEvent.TaskStep event) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode step = root.putObject("task_step");
        step.put("task_id", event.taskId());
        step.put("step", event.step());
        step.put("type", event.type());
        step.put("status", event.status());
        if (event.label() != null) {
            step.put("label", event.label());
        }
        if (event.durationMs() != null) {
            step.put("duration_ms", event.durationMs());
        }
        return root.toString();
    }

    private String serializeTaskStateChange(StreamEvent.TaskStateChange event) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode task = root.putObject("task");
        task.put("id", event.taskId());
        task.put("state", event.state());
        if (event.reason() != null) {
            task.put("reason", event.reason());
        }
        if (event.totalSteps() != null) {
            task.put("total_steps", event.totalSteps());
        }
        if (event.totalDurationMs() != null) {
            task.put("total_duration_ms", event.totalDurationMs());
        }
        return root.toString();
    }

    private String serializeIterationComplete(
            StreamEvent.IterationComplete event) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode iter = root.putObject("iteration");
        iter.put("number", event.iteration());
        iter.put("completed", true);
        return root.toString();
    }

    private String serializeMemoryEvent(StreamEvent.MemoryEvent event) {
        ObjectNode root = objectMapper.createObjectNode();
        ObjectNode memory = root.putObject("memory");
        memory.put("type", event.type().name().toLowerCase(Locale.ROOT));
        memory.put("count", event.count());
        if (event.summary() != null) {
            memory.put("summary", event.summary());
        }
        return root.toString();
    }

    private ObjectNode chunkEnvelope(String completionId, String model,
                                     long createdAt) {
        ObjectNode root = objectMapper.createObjectNode();
        root.put("id", "chatcmpl-" + completionId);
        root.put("object", OBJECT_TYPE);
        root.put("created", createdAt);
        root.put("model", model);
        return root;
    }

    private void addChoice(ObjectNode root, ObjectNode deltaNode,
                           String finishReason) {
        ArrayNode choices = root.putArray("choices");
        ObjectNode choice = choices.addObject();
        choice.set("delta", deltaNode);
        choice.put("index", 0);
        if (finishReason != null) {
            choice.put("finish_reason", finishReason);
        }
    }
}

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

import java.util.ArrayList;
import java.util.List;

public final class ResponseAccumulator {

    // Safety cap: prevents OOM from a runaway or malicious provider stream.
    static final int MAX_CONTENT_LENGTH = 2_097_152; // 2 MB of chars

    private final StringBuilder content = new StringBuilder();
    private int artifactChars;
    private final List<AccumulatedArtifact> artifacts = new ArrayList<>();
    enum Counter { INPUT, OUTPUT, REASONING, CACHE_READ, CACHE_WRITE }
    private final java.util.EnumSet<Counter> missing = java.util.EnumSet.noneOf(Counter.class);
    private StreamEvent.UsageReport usageReport;
    private StreamEvent.UsageReport lastCall;
    private StreamEvent.FinishEvent finishEvent;
    private String agentTaskId;
    private ResponseProvenance.Snapshot provenance;

    ResponseProvenance.Snapshot provenance() { return provenance; }
    private String resolvedModelId;
    private volatile String agentLastParentId;

    public void observe(StreamEvent event) {
        switch (event) {
            case StreamEvent.ProvenanceEvent proof -> provenance = proof.snapshot();
            case StreamEvent.ContentDelta delta -> {
                if (delta.text() != null) {
                    requireCapacity(content.length(), delta.text().length());
                    content.append(delta.text());
                }
            }
            case StreamEvent.ArtifactEvent artifact ->
                    accumulateArtifact(artifact);
            case StreamEvent.UsageReport report -> {
                if (lastCall != null && lastCall.callIndex() != null && report.callIndex() != null
                        && report.callIndex() <= lastCall.callIndex()) return;
                lastCall = report;
                if (report.inputTokens() == null) missing.add(Counter.INPUT);
                if (report.outputTokens() == null) missing.add(Counter.OUTPUT);
                if (report.reasoningTokens() == null) missing.add(Counter.REASONING);
                if (report.cacheReadTokens() == null) missing.add(Counter.CACHE_READ);
                if (report.cacheWriteTokens() == null) missing.add(Counter.CACHE_WRITE);
                usageReport = mergeUsage(usageReport, report);
            }
            case StreamEvent.FinishEvent finish -> {
                this.finishEvent = finish;
                if (finish.reason() == FinishReason.TOOL_CALL) {
                    content.setLength(0);
                }
            }
            case StreamEvent.ValidatedAuxEvent validated -> {
                if (validated.request() != null) {
                    var request = validated.request();
                    resolvedModelId = request.auxiliaryFields() == null ? request.modelIdentifier()
                            : request.auxiliaryFields().getOrDefault(PipelineRequestKeys.RESOLVED_MODEL_ID, request.modelIdentifier());
                }
            }
            case StreamEvent.TaskStarted started ->
                    this.agentTaskId = started.taskId();
            case StreamEvent.AgentParentResolved resolved ->
                    this.agentLastParentId = resolved.lastParentId();
            default -> {}
        }
    }

    private void accumulateArtifact(StreamEvent.ArtifactEvent event) {
        if (event.artifactId() == null) return;
        int idx = -1;
        for (int i = 0; i < artifacts.size(); i++) {
            if (artifacts.get(i).artifactId().equals(event.artifactId())) {
                idx = i;
                break;
            }
        }
        int incoming = event.content() == null ? 0 : event.content().length();
        requireCapacity(artifactChars, incoming);
        artifactChars += incoming;
        AccumulatedArtifact current;
        if (idx < 0) {
            if (artifacts.size() >= 200) throw new IllegalStateException("Too many Canvas items");
            current = new AccumulatedArtifact(
                    event.artifactId(),
                    event.type() == null || event.type().isBlank() ? "code" : event.type(),
                    event.title(),
                    event.language(),
                    new StringBuilder(),
                    null);
            artifacts.add(current);
            idx = artifacts.size() - 1;
        } else {
            current = artifacts.get(idx);
        }
        if (event.content() != null) {
            current.contentBuilder().append(event.content());
        }
        String title = (event.title() != null && current.title() == null)
                ? event.title() : current.title();
        String versionId = event.versionId() != null
                ? event.versionId() : current.versionId();
        if (!java.util.Objects.equals(title, current.title())
                || !java.util.Objects.equals(versionId, current.versionId())) {
            artifacts.set(idx, new AccumulatedArtifact(
                    current.artifactId(), current.type(), title,
                    current.language(), current.contentBuilder(),
                    versionId));
        }
    }

    public String getResolvedModelId(String fallback) {
        return resolvedModelId != null ? resolvedModelId : fallback;
    }

    private static void requireCapacity(int accumulated, int incoming) {
        if (incoming > MAX_CONTENT_LENGTH - accumulated) {
            throw new IllegalStateException("Response content exceeds maximum length");
        }
    }

    public String getContent() {
        return content.isEmpty() ? null : content.toString();
    }

    public boolean hasContent() {
        return !content.isEmpty();
    }

    public List<AccumulatedArtifact> getArtifacts() {
        return artifacts;
    }

    /** A streamed opening is provisional until its matching closing tag. */
    void finishArtifacts() {
        artifacts.removeIf(a -> !"complete".equals(a.versionId())
                || a.contentBuilder().chars().allMatch(Character::isWhitespace));
        if (content.chars().allMatch(Character::isWhitespace)) content.setLength(0);
    }

    public boolean hasArtifacts() {
        return !artifacts.isEmpty();
    }

    public StreamEvent.UsageReport getUsageReport() {
        return usageReport;
    }

    public FinishReason getFinishReason() {
        return finishEvent != null ? finishEvent.reason() : null;
    }

    boolean complete(Counter counter) {
        return lastCall != null && !missing.contains(counter);
    }

    // The persisted message count has no lower-bound flag.
    public Integer getOutputTokens() {
        return complete(Counter.OUTPUT) ? usageReport.outputTokens() : null;
    }

    public String getAgentTaskId() {
        return agentTaskId;
    }

    /** Returns the last parent ID from agent intermediate messages, or null. */
    public String getAgentLastParentId() {
        return agentLastParentId;
    }

    private static StreamEvent.UsageReport mergeUsage(
            StreamEvent.UsageReport existing, StreamEvent.UsageReport incoming) {
        if (existing == null) {
            return incoming;
        }
        return new StreamEvent.UsageReport(
                sumOptional(existing.inputTokens(), incoming.inputTokens()),
                sumOptional(existing.outputTokens(), incoming.outputTokens()),
                sumOptional(existing.reasoningTokens(), incoming.reasoningTokens()),
                sumOptional(existing.cacheReadTokens(), incoming.cacheReadTokens()),
                sumOptional(existing.cacheWriteTokens(), incoming.cacheWriteTokens()));
    }

    private static Integer sumOptional(Integer left, Integer right) {
        if (left == null) return right;
        if (right == null) return left;
        return Math.addExact(left, right);
    }

    public record AccumulatedArtifact(
            String artifactId,
            String type,
            String title,
            String language,
            StringBuilder contentBuilder,
            String versionId) {

        public String content() {
            return contentBuilder != null && !contentBuilder.isEmpty()
                    ? contentBuilder.toString() : null;
        }
    }
}

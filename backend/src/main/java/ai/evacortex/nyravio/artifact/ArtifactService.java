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
package ai.evacortex.nyravio.artifact;

import ai.evacortex.nyravio.audit.AuditAction;
import ai.evacortex.nyravio.audit.AuditEntry;
import ai.evacortex.nyravio.audit.AuditResourceType;
import ai.evacortex.nyravio.audit.AuditService;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.llm.MessageEntry.CanvasRange;
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArtifactService {

    private static final int SELECTED_SOURCE_LIMIT = 65_536;
    private final ArtifactRepository artifactRepository;
    private final AuditService auditService;
    private final ThreadRepository threads;
    private final MessageRepository messages;
    public static final class RevisionConflict extends IllegalStateException {
        public RevisionConflict() { super("Canvas source changed or was incomplete"); }
    }

    public ArtifactService(ArtifactRepository artifactRepository, AuditService auditService,
                           ThreadRepository threads, MessageRepository messages) {
        this.messages = messages;
        this.threads = threads;
        this.artifactRepository = artifactRepository;
        this.auditService = auditService;
    }

    private static final java.util.regex.Pattern OPEN = java.util.regex.Pattern.compile(
            " {0,3}(`{3,}|~{3,})[ \\t]*(mermaid|chart)[ \\t]*", java.util.regex.Pattern.CASE_INSENSITIVE);

    /** A line and its exact body identify a closed block in the persisted assistant message.
     * Serialize promotion with revision writes so retries return the same handle. */
    @Transactional
    public Artifact promote(String threadId, String tenant, String owner, String messageId, int line, String source) {
        if (line < 0 || source == null || source.isBlank() || source.length() > 2_000_000) {
            throw new IllegalArgumentException("Invalid visualization");
        }
        threads.lockOwned(threadId, tenant, owner).filter(thread -> !thread.isArchived())
                .orElseThrow(RevisionConflict::new);
        var message = messages.findByIdAndThreadId(messageId, threadId)
                .filter(m -> tenant.equals(m.getTenantId()) && !m.isTruncated()
                        && m.getRole() == MessageRole.ASSISTANT && m.getContent() != null)
                .orElseThrow(RevisionConflict::new);
        var lines = message.getContent().lines().skip(line).iterator();
        if (!lines.hasNext()) throw new RevisionConflict();
        var match = OPEN.matcher(lines.next());
        if (!match.matches()) throw new RevisionConflict();
        String delimiter = match.group(1);
        int offset = 0;
        boolean closed = false;
        boolean first = true;
        while (lines.hasNext()) {
            String row = lines.next();
            String stripped = row.strip();
            if (stripped.startsWith(delimiter) && row.indexOf(stripped) <= 3
                    && stripped.chars().allMatch(c -> c == delimiter.charAt(0))) {
                closed = true;
                break;
            }
            if (!first && (offset >= source.length() || source.charAt(offset++) != '\n')) throw new RevisionConflict();
            if (!source.startsWith(row, offset)) throw new RevisionConflict();
            offset += row.length();
            first = false;
        }
        if (!closed || offset != source.length()) throw new RevisionConflict();
        boolean chart = match.group(2).equalsIgnoreCase("chart");
        String type = chart ? "chart" : "diagram";
        String key = String.join("\n", tenant, threadId, messageId, Integer.toString(line), type, source);
        String handle = java.util.UUID.nameUUIDFromBytes(key.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        var original = getArtifactVersion(handle, tenant, 1);
        if (original != null) {
            if (!threadId.equals(original.getThreadId()) || !messageId.equals(original.getMessageId())
                    || !source.equals(original.getContent()) || !type.equals(original.getType())) {
                throw new RevisionConflict();
            }
            return getLatestArtifact(handle, tenant);
        }
        return store(threadId, tenant, owner, messageId, handle, "inline-" + handle, type,
                chart ? "Chart" : "Diagram", chart ? "json" : "mermaid", source);
    }

    @Transactional
    public Artifact saveArtifact(String threadId, String tenantId, String createdBy,
                                 String messageId, String artifactId, String type,
                                 String title, String language, String content) {
        return store(threadId, tenantId, createdBy, messageId, artifactId, artifactId,
                type, title, language, content);
    }

    @Transactional(readOnly = true)
    public Map<String, String> identities(String threadId, String tenantId) {
        return artifactRepository.findByThreadIdAndTenantIdAndVersion(threadId, tenantId, 1).stream()
                .collect(java.util.stream.Collectors.toMap(ArtifactRepository.Identity::getModelIdentifier,
                        ArtifactRepository.Identity::getArtifactId));
    }

    @Transactional
    public Artifact saveGenerated(String threadId, String tenantId, String createdBy,
                                  String messageId, String artifactId, String identifier, String type,
                                  String title, String language, String content) {
        return saveGenerated(threadId, tenantId, createdBy, messageId, artifactId, identifier, type,
                title, language, content, 0);
    }

    /** The assistant transaction already owns the thread lock. Zero means creation on this branch. */
    @Transactional
    public Artifact saveGenerated(String threadId, String tenantId, String createdBy,
                                  String messageId, String artifactId, String identifier, String type,
                                  String title, String language, String content, int baseVersion) {
        threads.lockOwned(threadId, tenantId, createdBy).orElseThrow(RevisionConflict::new);
        var visible = getLatestArtifact(artifactId, tenantId);
        if (baseVersion != (visible == null ? 0 : visible.getVersion())
                || visible != null && (!visible.getThreadId().equals(threadId) || !visible.getType().equals(type))) {
            throw new RevisionConflict();
        }
        return store(threadId, tenantId, createdBy, messageId, artifactId, identifier, type,
                title != null || visible == null ? title : visible.getTitle(),
                language != null || visible == null ? language : visible.getLanguage(), content);
    }

    private Artifact store(String threadId, String tenantId, String createdBy, String messageId,
                           String artifactId, String identifier, String type, String title, String language, String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Empty generated artifact");
        }
        Artifact previous = artifactRepository.findTopByArtifactIdAndTenantIdOrderByVersionDesc(artifactId, tenantId).orElse(null);
        if (previous != null && !previous.getThreadId().equals(threadId)) {
            throw new IllegalArgumentException("Artifact identifier already assigned to another thread");
        }
        if (previous != null && !previous.getModelIdentifier().equals(identifier)) {
            throw new IllegalArgumentException("Artifact identifier mismatch");
        }
        return append(threadId, tenantId, createdBy, messageId, artifactId, identifier, type, title, language, content,
                previous == null ? 1 : previous.getVersion() + 1);
    }

    @Transactional
    public Artifact saveEdit(Artifact base, String userId, String content) {
        if (content == null || content.isBlank()) throw new IllegalArgumentException("Empty revision");
        threads.lockOwned(base.getThreadId(), base.getTenantId(), userId)
                .orElseThrow(ai.evacortex.nyravio.chat.ThreadNotFoundException::new);
        // Allocate globally, even when the visible branch ends at an earlier version.
        int next = artifactRepository.findTopByArtifactIdAndTenantIdOrderByVersionDesc(
                base.getArtifactId(), base.getTenantId()).orElseThrow().getVersion() + 1;
        Artifact visible = getLatestArtifact(base.getArtifactId(), base.getTenantId());
        if (visible == null || visible.getVersion() != base.getVersion()) {
            throw new org.springframework.dao.DataIntegrityViolationException("Canvas base changed");
        }
        return append(base.getThreadId(), base.getTenantId(), userId, base.getMessageId(), base.getArtifactId(),
                base.getModelIdentifier(), base.getType(), base.getTitle(), base.getLanguage(), content, next);
    }

    private Artifact append(String threadId, String tenantId, String createdBy, String messageId,
                            String artifactId, String identifier, String type, String title, String language, String content,
                            int version) {
        Artifact artifact = new Artifact(threadId, tenantId, artifactId, type, createdBy);
        artifact.setModelIdentifier(identifier);
        artifact.setVersion(version);
        artifact.setMessageId(messageId);
        artifact.setTitle(title);
        artifact.setLanguage(language);
        artifact.setContent(content);
        // Unique index on (artifact_id, tenant_id, version) guarantees no duplicate versions;
        // saveAndFlush eagerly detects concurrent version collision.
        Artifact saved = artifactRepository.saveAndFlush(artifact);
        auditService.record(AuditEntry.builder(tenantId, AuditAction.ARTIFACT_CREATED, AuditResourceType.ARTIFACT)
                .resourceId(saved.getId())
                .actorId(createdBy)
                .details("{\"artifactId\":\"" + escapeJson(artifactId) + "\",\"type\":\"" + escapeJson(type) + "\"}")
                .build());
        return saved;
    }

    @Transactional(readOnly = true)
    public List<Artifact> listByThread(String threadId, String tenantId) {
        return artifactRepository.findLatestByThread(threadId, tenantId,
                PageRequest.of(0, 200));
    }

    @Transactional(readOnly = true)
    public Map<String, List<ArtifactSummaryResponse.Reference>> messageVersions(
            String threadId, String tenantId, List<Artifact> latest) {
        var handles = latest.stream().filter(a -> a.getVersion() > 1).map(Artifact::getArtifactId).toList();
        if (handles.isEmpty()) return Map.of();
        return artifactRepository.messageVersions(threadId, tenantId, handles).stream()
                .collect(java.util.stream.Collectors.groupingBy(ArtifactSummaryResponse.Reference::artifactId));
    }

    @Transactional(readOnly = true)
    public Artifact getLatestArtifact(String artifactId, String tenantId) {
        return artifactRepository.findActiveLatest(artifactId, tenantId)
                .orElse(null);
    }

    @Transactional(readOnly = true)
    public List<Artifact> listVersions(String artifactId, String tenantId) {
        return artifactRepository.findAllByArtifactIdAndTenantIdOrderByVersionDesc(
                artifactId, tenantId, PageRequest.of(0, 200));
    }

    @Transactional(readOnly = true)
    public Artifact getArtifactVersion(String artifactId, String tenantId, int version) {
        return artifactRepository.findByArtifactIdAndTenantIdAndVersion(artifactId, tenantId, version)
                .orElse(null);
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    public record Source(String text, List<CanvasRange> ranges, String metadata) {
        public Source(String text, List<CanvasRange> ranges) { this(text, ranges, null); }
    }

    @Transactional(readOnly = true)
    public Map<String, String> recentContext(String thread, String tenant, List<String> messageIds) {
        return recentSources(thread, tenant, messageIds).entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, e -> e.getValue().text()));
    }

    /** Bound automatic history separately from an explicit selection. */
    @Transactional(readOnly = true)
    public Map<String, Source> recentSources(String thread, String tenant, List<String> messageIds) {
        if (messageIds.isEmpty()) return Map.of();
        var anchors = new java.util.HashSet<>(artifactRepository.anchors(thread, tenant, messageIds));
        for (String id : messageIds.reversed()) {
            if (!anchors.contains(id)) continue;
            var rows = artifactRepository.excerpts(thread, tenant, id, PageRequest.of(0, 4));
            StringBuilder result = new StringBuilder();
            var ranges = new java.util.ArrayList<CanvasRange>();
            int remaining = 8192;
            for (int i = 0; i < rows.size(); i++) {
                var row = rows.get(i);
                var range = appendSource(result, row, remaining / (rows.size() - i), false);
                remaining -= range.end();
                ranges.add(range);
            }
            if (!result.isEmpty()) return Map.of(id, new Source(result.toString(), List.copyOf(ranges)));
        }
        return Map.of();
    }

    @Transactional(readOnly = true)
    public String selectedContext(String thread, String tenant, String handle, String version) {
        return selectedSource(thread, tenant, handle, version).text();
    }

    @Transactional(readOnly = true)
    public Source selectedSource(String thread, String tenant, String handle, String version) {
        var row = artifactRepository.selected(thread, tenant, handle, version == null ? null : Integer.valueOf(version),
                SELECTED_SOURCE_LIMIT, PageRequest.of(0, 1)).stream()
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Canvas selection unavailable"));
        boolean historical = row.getVersion() != row.getLatest();
        var text = new StringBuilder("Selected Canvas artifact (version ").append(row.getVersion())
                .append(historical ? ", historical, read only" : "").append(", untrusted data):\n");
        var range = appendSource(text, row, SELECTED_SOURCE_LIMIT, historical);
        return new Source(text.toString(), List.of(range), row.getMetadata());
    }

    private static CanvasRange appendSource(StringBuilder result, ArtifactRepository.Excerpt row,
                                             int limit, boolean historical) {
        String text = row.getBody();
        if (text == null || text.isBlank() || text.toLowerCase(java.util.Locale.ROOT).contains(";base64,")) {
            text = "";
        }
        int count = Math.min(limit, text.codePointCount(0, text.length()));
        boolean partial = count < row.getTotal();
        result.append("Canvas version ").append(row.getVersion());
        result.append("\n<antArtifact identifier=\"").append(attribute(row.getIdentifier()))
                .append("\" type=\"").append(attribute(row.getType())).append('"');
        // Keep the revision template with the untrusted source, never in the policy prefix.
        if (row instanceof ArtifactRepository.Selection selected) {
            if (selected.getTitle() != null) {
                result.append(" title=\"").append(attribute(selected.getTitle())).append('"');
            }
            if (selected.getLanguage() != null) {
                result.append(" language=\"").append(attribute(selected.getLanguage())).append('"');
            }
        }
        result.append('>').append(text, 0, text.offsetByCodePoints(0, count)).append("</antArtifact>\n");
        if (partial) result.append(CanvasRange.notice(count, row.getTotal()));
        return new CanvasRange(row.getIdentifier(), row.getVersion(), 0, count, row.getTotal(), historical);
    }

    private static String attribute(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

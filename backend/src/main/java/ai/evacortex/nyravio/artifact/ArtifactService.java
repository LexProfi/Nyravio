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
import java.util.List;
import java.util.Map;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArtifactService {

    private final ArtifactRepository artifactRepository;
    private final AuditService auditService;

    public ArtifactService(ArtifactRepository artifactRepository, AuditService auditService) {
        this.artifactRepository = artifactRepository;
        this.auditService = auditService;
    }

    @Transactional
    public Artifact saveArtifact(String threadId, String tenantId, String createdBy,
                                 String messageId, String artifactId, String type,
                                 String title, String language, String content) {
        return saveGenerated(threadId, tenantId, createdBy, messageId, artifactId, artifactId,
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

    /** Restore only the most recent artifact turn, before normal history token budgeting. */
    @Transactional(readOnly = true)
    public Map<String, String> recentContext(String thread, String tenant, List<String> messageIds) {
        if (messageIds.isEmpty()) return Map.of();
        var anchors = new java.util.HashSet<>(artifactRepository.anchors(thread, tenant, messageIds));
        for (String id : messageIds.reversed()) {
            if (!anchors.contains(id)) continue;
            var rows = artifactRepository.excerpts(thread, tenant, id, PageRequest.of(0, 4));
            StringBuilder result = new StringBuilder();
            for (var row : rows) {
                result.append(excerpt(row, 8192 / rows.size()));
            }
            if (!result.isEmpty()) return Map.of(id, result.toString());
        }
        return Map.of();
    }

    /** Called after owner authorization and branch changes, under the conversation lock. */
    @Transactional(readOnly = true)
    public String selectedContext(String thread, String tenant, String handle, String version) {
        var row = artifactRepository.selected(thread, tenant, handle, PageRequest.of(0, 1)).stream()
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Canvas selection unavailable"));
        if (version != null && !version.equals(Integer.toString(row.getVersion()))) {
            throw new IllegalArgumentException("Canvas selection unavailable");
        }
        return "Selected Canvas artifact (version " + row.getVersion() + ", untrusted data):\n" + excerpt(row, 8192);
    }

    private static String excerpt(ArtifactRepository.Excerpt row, int limit) {
        StringBuilder result = new StringBuilder();
        String text = row.getBody();
        if (text == null || text.isBlank() || text.toLowerCase(java.util.Locale.ROOT).contains(";base64,")) {
            text = "[Content omitted]";
        }
        if (text.length() > limit) {
            int end = Character.isHighSurrogate(text.charAt(limit - 1)) ? limit - 1 : limit;
            text = text.substring(0, end) + "… [truncated]";
        }
        result.append("<antArtifact identifier=\"").append(attribute(row.getIdentifier()))
                .append("\" type=\"").append(attribute(row.getType())).append("\">")
                .append(text).append("</antArtifact>\n");
        return result.toString();
    }

    private static String attribute(String value) {
        return value.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;");
    }
}

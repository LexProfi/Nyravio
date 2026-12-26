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

import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ArtifactController {

    private final ArtifactService artifactService;
    private final ThreadService threadService;

    public ArtifactController(ArtifactService artifactService, ThreadService threadService) {
        this.artifactService = artifactService;
        this.threadService = threadService;
    }

    @GetMapping("/threads/{threadId}/artifacts")
    public ResponseEntity<List<ArtifactSummaryResponse>> listArtifacts(
            @PathVariable String threadId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();
        // Verify thread ownership (anti-enumeration)
        threadService.getThread(threadId, claims.tenantId(), claims.subject());
        List<Artifact> artifacts = artifactService.listByThread(threadId, claims.tenantId());
        var references = artifactService.messageVersions(threadId, claims.tenantId(), artifacts);
        return ResponseEntity.ok(artifacts.stream().map(a -> ArtifactSummaryResponse.from(a,
                references.getOrDefault(a.getArtifactId(), List.of()))).toList());
    }

    @GetMapping("/artifacts/{artifactId}")
    public ResponseEntity<ArtifactResponse> getArtifact(
            @PathVariable String artifactId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();
        Artifact artifact = artifactService.getLatestArtifact(artifactId, claims.tenantId());
        if (artifact == null) return ResponseEntity.notFound().build();
        // Verify the requesting user owns the parent thread
        threadService.getThread(artifact.getThreadId(), claims.tenantId(), claims.subject());
        return ResponseEntity.ok(ArtifactResponse.from(artifact));
    }

    public record VisualizationRequest(int line, String source) {}
    public record CanvasHandle(String artifactId) {}

    @PostMapping("/threads/{threadId}/messages/{messageId}/visualizations")
    public ResponseEntity<CanvasHandle> openVisualization(@PathVariable String threadId,
            @PathVariable String messageId, @RequestBody VisualizationRequest body, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();
        threadService.getThread(threadId, claims.tenantId(), claims.subject());
        try {
            Artifact artifact = artifactService.promote(threadId, claims.tenantId(), claims.subject(),
                    messageId, body.line(), body.source());
            return ResponseEntity.ok(new CanvasHandle(artifact.getArtifactId()));
        } catch (ArtifactService.RevisionConflict conflict) {
            return ResponseEntity.status(409).build();
        } catch (IllegalArgumentException invalid) {
            return ResponseEntity.badRequest().build();
        }
    }

    public record VersionRequest(String content, int baseVersion) {}

    @PostMapping("/artifacts/{artifactId}/versions")
    public ResponseEntity<ArtifactVersionSummary> createVersion(
            @PathVariable String artifactId, @RequestBody VersionRequest edit, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();
        if (edit.content() == null || edit.content().isBlank() || edit.baseVersion() < 1) return ResponseEntity.badRequest().build();
        if (edit.content().length() > 2_000_000) return ResponseEntity.status(413).build();
        Artifact latest = artifactService.getLatestArtifact(artifactId, claims.tenantId());
        if (latest == null) return ResponseEntity.notFound().build();
        threadService.getThread(latest.getThreadId(), claims.tenantId(), claims.subject());
        if (latest.getVersion() != edit.baseVersion()) return ResponseEntity.status(409).build();
        try {
            Artifact saved = artifactService.saveEdit(latest, claims.subject(), edit.content());
            return ResponseEntity.status(201).body(ArtifactVersionSummary.from(saved));
        } catch (org.springframework.dao.DataIntegrityViolationException conflict) {
            // The unique version constraint arbitrates concurrent edits of the same revision.
            return ResponseEntity.status(409).build();
        }
    }

    @GetMapping("/artifacts/{artifactId}/versions")
    public ResponseEntity<List<ArtifactVersionSummary>> listVersions(
            @PathVariable String artifactId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();
        Artifact latest = artifactService.getLatestArtifact(artifactId, claims.tenantId());
        if (latest == null) return ResponseEntity.notFound().build();
        threadService.getThread(latest.getThreadId(), claims.tenantId(), claims.subject());
        List<Artifact> versions = artifactService.listVersions(artifactId, claims.tenantId());
        return ResponseEntity.ok(versions.stream().map(ArtifactVersionSummary::from).toList());
    }

    @GetMapping("/artifacts/{artifactId}/versions/{version}")
    public ResponseEntity<ArtifactResponse> getArtifactVersion(
            @PathVariable String artifactId, @PathVariable int version,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(401).build();
        if (version < 1) return ResponseEntity.badRequest().build();
        Artifact artifact = artifactService.getArtifactVersion(artifactId, claims.tenantId(), version);
        if (artifact == null) return ResponseEntity.notFound().build();
        threadService.getThread(artifact.getThreadId(), claims.tenantId(), claims.subject());
        return ResponseEntity.ok(ArtifactResponse.from(artifact));
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

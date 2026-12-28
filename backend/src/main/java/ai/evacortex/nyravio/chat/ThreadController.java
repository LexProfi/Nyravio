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
package ai.evacortex.nyravio.chat;

import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.task.BackgroundTaskService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/threads")
public class ThreadController {

    private final ThreadService threadService;
    private final BackgroundTaskService backgroundTaskService;
    private final ConversationExportService exportService;

    public ThreadController(ThreadService threadService,
                            BackgroundTaskService backgroundTaskService,
                            ConversationExportService exportService) {
        this.threadService = threadService;
        this.backgroundTaskService = backgroundTaskService;
        this.exportService = exportService;
    }

    @PostMapping
    public ResponseEntity<ThreadResponse> create(
            @Valid @RequestBody CreateThreadRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        if (Boolean.TRUE.equals(body.deferUntilFirstTurn())) {
            if (body.title() != null || body.modelId() != null || body.systemPromptOverride() != null) {
                throw new IllegalArgumentException("Deferred threads accept only a project");
            }
            return ResponseEntity.ok(ThreadResponse.from(threadService.draftThread(
                    claims.tenantId(), claims.subject(), body.projectId())));
        }
        ChatThread thread = threadService.createThread(
                claims.tenantId(), claims.subject(),
                body.title(), body.projectId(),
                body.modelId(), body.systemPromptOverride());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ThreadResponse.from(thread));
    }

    @GetMapping
    public ResponseEntity<Page<ThreadResponse>> list(
            Pageable pageable,
            @RequestParam(required = false, defaultValue = "false") boolean archived,
            @RequestParam(required = false) String projectId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<ThreadResponse> page;
        if (projectId != null && !projectId.isBlank()) {
            page = threadService
                    .listProjectThreads(claims.tenantId(), claims.subject(),
                            projectId, pageable)
                    .map(ThreadResponse::from);
        } else if (archived) {
            page = threadService
                    .listArchivedThreads(claims.tenantId(), claims.subject(), pageable)
                    .map(ThreadResponse::from);
        } else {
            page = threadService
                    .listThreads(claims.tenantId(), claims.subject(), pageable)
                    .map(ThreadResponse::from);
        }
        return ResponseEntity.ok(page);
    }

    @GetMapping("/{threadId}")
    public ResponseEntity<ThreadResponse> get(
            @PathVariable String threadId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatThread thread = threadService.getThread(
                threadId, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(ThreadResponse.from(thread));
    }

    @PostMapping("/{threadId}/read/{answerId}")
    public ResponseEntity<ThreadService.ReadState> acknowledge(@PathVariable String threadId,
            @PathVariable String answerId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return ResponseEntity.ok(threadService.acknowledge(threadId, claims.tenantId(), claims.subject(), answerId));
    }

    @GetMapping("/{threadId}/export")
    public ResponseEntity<byte[]> export(
            @PathVariable String threadId,
            @RequestParam(required = false, defaultValue = "markdown") String format,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatThread thread = threadService.getThread(
                threadId, claims.tenantId(), claims.subject());
        String markdown = exportService.exportAsMarkdown(thread);
        byte[] content = markdown.getBytes(StandardCharsets.UTF_8);

        String filename = sanitizeFilename(thread.getTitle()) + ".md";
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "markdown", StandardCharsets.UTF_8));
        headers.setContentDisposition(
                ContentDisposition.attachment().filename(filename, StandardCharsets.UTF_8).build());

        return ResponseEntity.ok().headers(headers).body(content);
    }

    private static String sanitizeFilename(String title) {
        if (title == null || title.isBlank()) return "conversation";
        return title.strip()
                .replaceAll("[^a-zA-Z0-9\\s_-]", "")
                .replaceAll("\\s+", "_")
                .substring(0, Math.min(title.strip().length(), 80));
    }

    @PatchMapping("/{threadId}")
    public ResponseEntity<ThreadResponse> update(
            @PathVariable String threadId,
            @Valid @RequestBody UpdateThreadRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatThread thread = threadService.updateThread(
                threadId, claims.tenantId(), claims.subject(),
                body.title(), body.pinned(), body.archived(),
                body.systemPromptOverride(), body.memoryExtractionEnabled());
        return ResponseEntity.ok(ThreadResponse.from(thread));
    }

    @PostMapping("/{threadId}/archive")
    public ResponseEntity<ThreadResponse> archive(
            @PathVariable String threadId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatThread thread = threadService.archiveThread(
                threadId, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(ThreadResponse.from(thread));
    }

    @PostMapping("/{threadId}/generate-title")
    public ResponseEntity<ThreadResponse> generateTitle(
            @PathVariable String threadId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatThread thread = threadService.getThread(
                threadId, claims.tenantId(), claims.subject());
        backgroundTaskService.generateTitleSync(
                threadId, claims.tenantId(), claims.subject(),
                thread.getModelId());
        ChatThread updated = threadService.getThread(
                threadId, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(ThreadResponse.from(updated));
    }

    @PostMapping("/{threadId}/share")
    public ResponseEntity<Map<String, String>> share(
            @PathVariable String threadId,
            @RequestParam(name = "expiresInHours", required = false) Integer expiresInHours,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Duration expiration = expiresInHours != null && expiresInHours > 0
                ? Duration.ofHours(expiresInHours) : null;
        String shareId = threadService.generateShareId(
                claims.tenantId(), claims.subject(), threadId, expiration);
        return ResponseEntity.ok(Map.of("shareId", shareId));
    }

    @DeleteMapping("/{threadId}/share")
    public ResponseEntity<Void> revokeShare(
            @PathVariable String threadId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        threadService.revokeShareId(
                claims.tenantId(), claims.subject(), threadId);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{threadId}")
    public ResponseEntity<Void> delete(
            @PathVariable String threadId, HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        threadService.permanentDeleteThread(
                claims.tenantId(), claims.subject(), threadId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/batch/archive")
    public ResponseEntity<Map<String, Integer>> batchArchive(
            @Valid @RequestBody BatchThreadIdsRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int count = threadService.batchArchive(
                claims.tenantId(), claims.subject(), body.threadIds());
        return ResponseEntity.ok(Map.of("updated", count));
    }

    @PostMapping("/batch/unarchive")
    public ResponseEntity<Map<String, Integer>> batchUnarchive(
            @Valid @RequestBody BatchThreadIdsRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int count = threadService.batchUnarchive(
                claims.tenantId(), claims.subject(), body.threadIds());
        return ResponseEntity.ok(Map.of("updated", count));
    }

    @PostMapping("/batch/delete")
    public ResponseEntity<Map<String, Integer>> batchDelete(
            @Valid @RequestBody BatchThreadIdsRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        int count = threadService.batchDelete(
                claims.tenantId(), claims.subject(), body.threadIds());
        return ResponseEntity.ok(Map.of("deleted", count));
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

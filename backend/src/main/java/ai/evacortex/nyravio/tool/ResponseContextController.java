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
package ai.evacortex.nyravio.tool;

import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.corpus.DocumentCitationService;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.llm.ResponseProvenance;
import ai.evacortex.nyravio.preferences.ConversationSearchConsent;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.ObjectMapper;

/** Resolve revocable resources only on inspection, never once per row in a history page. */
@RestController
public class ResponseContextController {
    private final ThreadService threads;
    private final MessageRepository messages;
    private final ConversationSearchConsent consent;
    private final WorkspaceReads reads;
    private final DocumentCitationService documents;
    private final ObjectMapper json;

    ResponseContextController(ThreadService threads, MessageRepository messages, ConversationSearchConsent consent,
                              WorkspaceReads reads, DocumentCitationService documents, ObjectMapper json) {
        this.threads = threads;
        this.messages = messages;
        this.consent = consent;
        this.reads = reads;
        this.documents = documents;
        this.json = json;
    }

    public record Conversation(String threadId, String messageId, List<Integer> rounds) {}
    public record Context(List<DocumentCitationService.Source> documents, List<Conversation> conversations) {}

    @GetMapping("/api/threads/{threadId}/messages/{messageId}/context")
    public ResponseEntity<Context> inspect(@PathVariable String threadId, @PathVariable String messageId,
                                           HttpServletRequest request) {
        var claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) return ResponseEntity.status(401).build();
        var tenant = claims.tenantId();
        var user = claims.subject();
        var thread = threads.getThread(threadId, tenant, user);
        if (!threads.canAccessProject(thread)) return ResponseEntity.notFound().build();
        var answer = messages.findByIdAndThreadId(messageId, threadId)
                .filter(m -> tenant.equals(m.getTenantId()) && m.getRole() == MessageRole.ASSISTANT
                        && !m.isTruncated() && !m.isActiveGeneration() && m.getEditCount() == 0).orElse(null);
        if (answer == null) return ResponseEntity.notFound().build();
        var empty = new Context(List.of(), List.of());
        if (answer.getMetadata() == null || !answer.getMetadata().contains("\"privateReferences\"")) {
            return ResponseEntity.ok(empty);
        }
        var refs = json.treeToValue(json.readTree(answer.getMetadata()).get("privateReferences"),
                ResponseProvenance.References.class);
        String project = thread.getProjectId();
        if (!Objects.equals(project, refs.project())) return ResponseEntity.ok(empty);
        List<Conversation> conversations = List.of();
        if (!refs.conversations().isEmpty() && consent.allowed(tenant, user)) {
            var scope = new WorkspaceReads.Scope(tenant, user, project, threadId);
            var found = refs.conversations().stream().collect(Collectors.toMap(
                    ResponseProvenance.Conversation::message, ref -> ref));
            conversations = reads.anchors(scope, List.copyOf(found.keySet())).stream()
                    .filter(a -> found.get(a.messageId()).revision() == a.revision())
                    .map(a -> new Conversation(a.threadId(), a.messageId(), found.get(a.messageId()).rounds())).toList();
        }
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(new Context(documents.sources(tenant, user, project, refs.documents()), conversations));
    }
}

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
import ai.evacortex.nyravio.llm.ResponseProvenance;
import ai.evacortex.nyravio.preferences.ConversationSearchConsent;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/** Resolve revocable resources only on inspection, never once per row in a history page. */
@Service
public class ResponseContextService {
    private final ThreadService threads;
    private final MessageRepository messages;
    private final ConversationSearchConsent consent;
    private final WorkspaceReads reads;
    private final DocumentCitationService documents;
    private final ObjectMapper json;

    ResponseContextService(ThreadService threads, MessageRepository messages, ConversationSearchConsent consent,
                           WorkspaceReads reads, DocumentCitationService documents, ObjectMapper json) {
        this.threads = threads;
        this.messages = messages;
        this.consent = consent;
        this.reads = reads;
        this.documents = documents;
        this.json = json;
    }

    public record Conversation(String threadId, String messageId, String title, String projectId, List<Integer> rounds) {}
    public record Context(List<DocumentCitationService.Source> documents, List<Conversation> conversations) {}

    Context resolve(String tenant, String user, String threadId, String messageId) {
        var thread = threads.getThread(threadId, tenant, user);
        if (!threads.canAccessProject(thread)) return null;
        var answer = messages.findByIdAndThreadId(messageId, threadId)
                .filter(m -> tenant.equals(m.getTenantId()) && m.getRole() == MessageRole.ASSISTANT
                        && !m.isTruncated() && !m.isActiveGeneration() && m.getEditCount() == 0).orElse(null);
        if (answer == null) return null;
        var empty = new Context(List.of(), List.of());
        if (answer.getMetadata() == null || !answer.getMetadata().contains("\"privateReferences\"")) {
            return empty;
        }
        var refs = json.treeToValue(json.readTree(answer.getMetadata()).get("privateReferences"),
                ResponseProvenance.References.class);
        String project = thread.getProjectId();
        if (!Objects.equals(project, refs.project())) return empty;
        List<Conversation> conversations = List.of();
        if (!refs.conversations().isEmpty() && consent.allowed(tenant, user)) {
            var scope = new WorkspaceReads.Scope(tenant, user, project, threadId);
            var found = refs.conversations().stream()
                    .filter(ref -> !ref.rounds().isEmpty()).collect(Collectors.toMap(
                    ResponseProvenance.Conversation::message, ref -> ref));
            conversations = reads.anchors(scope, List.copyOf(found.keySet())).stream()
                    .filter(a -> found.get(a.messageId()).revision() == a.revision())
                    .map(a -> new Conversation(a.threadId(), a.messageId(), a.title(), project, found.get(a.messageId()).rounds())).toList();
        }
        return new Context(documents.sources(tenant, user, project, refs.documents()), conversations);
    }
}

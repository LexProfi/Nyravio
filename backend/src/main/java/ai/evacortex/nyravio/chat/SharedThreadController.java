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

import ai.evacortex.nyravio.tenant.TenantContext;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/shared")
public class SharedThreadController {

    private static final Logger log = LoggerFactory.getLogger(SharedThreadController.class);

    private final ThreadService threadService;
    private final MessageService messageService;
    private final ReactionService reactionService;
    private final MessageAttachmentReader attachments;
    private final SharedEndpointRateLimiter rateLimiter;

    SharedThreadController(ThreadService threadService,
                           MessageService messageService,
                           ReactionService reactionService,
                           MessageAttachmentReader attachments,
                           SharedEndpointRateLimiter rateLimiter) {
        this.threadService = threadService;
        this.messageService = messageService;
        this.reactionService = reactionService;
        this.attachments = attachments;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/{shareId}")
    public ResponseEntity<SharedThreadResponse> getSharedThread(
            @PathVariable String shareId, HttpServletRequest request) {
        rateLimiter.checkRate(request.getRemoteAddr());
        ChatThread thread = resolveSharedThread(shareId);
        return ResponseEntity.ok(SharedThreadResponse.from(thread));
    }

    @GetMapping("/{shareId}/messages")
    public ResponseEntity<Page<SharedMessageResponse>> getSharedMessages(
            @PathVariable String shareId, Pageable pageable,
            HttpServletRequest request) {
        rateLimiter.checkRate(request.getRemoteAddr());
        ChatThread thread = resolveSharedThread(shareId);
        String tenantId = thread.getTenantId();

        Page<ChatMessage> messagePage = messageService
                .listSharedMessagesByThreadId(thread.getId(), tenantId, pageable);

        List<ChatMessage> messages = messagePage.getContent();
        Set<String> messageIds = messages.stream()
                .map(ChatMessage::getId)
                .collect(Collectors.toSet());

        Map<String, List<ReactionResponse>> reactionsByMessage =
                reactionService.batchLoadReactions(messageIds);

        Map<String, List<AttachmentInfo>> attachmentsByMessage =
                attachments.forMessages(messageIds, tenantId);

        Page<SharedMessageResponse> page = messagePage.map(m ->
                SharedMessageResponse.from(m,
                        attachmentsByMessage.getOrDefault(m.getId(), List.of()),
                        reactionsByMessage.getOrDefault(m.getId(), List.of())));
        return ResponseEntity.ok(page);
    }

    /**
     * Resolves the shared thread and sets {@link TenantContext} from the
     * thread's own tenant identity.  This avoids depending on client-supplied
     * {@code X-Tenant-Id} which anonymous callers cannot provide in
     * multi-tenant deployments.
     */
    private ChatThread resolveSharedThread(String shareId) {
        ChatThread thread = threadService.getThreadByShareIdPublic(shareId);
        TenantContext.set(thread.getTenantId());
        return thread;
    }
}

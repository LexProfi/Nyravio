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

    private final ThreadService threadService;
    private final MessageService messageService;
    private final ReactionService reactionService;
    private final SharedEndpointRateLimiter rateLimiter;

    public SharedThreadController(ThreadService threadService,
                                  MessageService messageService,
                                  ReactionService reactionService,
                                  SharedEndpointRateLimiter rateLimiter) {
        this.threadService = threadService;
        this.messageService = messageService;
        this.reactionService = reactionService;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping("/{shareId}")
    public ResponseEntity<SharedThreadResponse> getSharedThread(
            @PathVariable String shareId, HttpServletRequest request) {
        rateLimiter.checkRate(request.getRemoteAddr());
        String tenantId = TenantContext.require();
        ChatThread thread = threadService.getThreadByShareId(tenantId, shareId);
        return ResponseEntity.ok(SharedThreadResponse.from(thread));
    }

    @GetMapping("/{shareId}/messages")
    public ResponseEntity<Page<SharedMessageResponse>> getSharedMessages(
            @PathVariable String shareId, Pageable pageable,
            HttpServletRequest request) {
        rateLimiter.checkRate(request.getRemoteAddr());
        String tenantId = TenantContext.require();
        ChatThread thread = threadService.getThreadByShareId(tenantId, shareId);

        Page<ChatMessage> messagePage = messageService
                .listSharedMessagesByThreadId(thread.getId(), tenantId, pageable);

        Set<String> messageIds = messagePage.getContent().stream()
                .map(ChatMessage::getId)
                .collect(Collectors.toSet());

        Map<String, List<ReactionResponse>> reactionsByMessage =
                reactionService.batchLoadReactions(messageIds);

        Page<SharedMessageResponse> page = messagePage.map(m ->
                SharedMessageResponse.from(m,
                        reactionsByMessage.getOrDefault(m.getId(), List.of()),
                        null));
        return ResponseEntity.ok(page);
    }
}

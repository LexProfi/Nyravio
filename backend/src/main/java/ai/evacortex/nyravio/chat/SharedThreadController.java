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
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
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
    private final MessageAttachmentRepository attachmentRepository;
    private final FileUploadRepository fileUploadRepository;
    private final SharedEndpointRateLimiter rateLimiter;

    public SharedThreadController(ThreadService threadService,
                                  MessageService messageService,
                                  ReactionService reactionService,
                                  MessageAttachmentRepository attachmentRepository,
                                  FileUploadRepository fileUploadRepository,
                                  SharedEndpointRateLimiter rateLimiter) {
        this.threadService = threadService;
        this.messageService = messageService;
        this.reactionService = reactionService;
        this.attachmentRepository = attachmentRepository;
        this.fileUploadRepository = fileUploadRepository;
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
                buildAttachmentMap(messages, tenantId);

        Page<SharedMessageResponse> page = messagePage.map(m ->
                SharedMessageResponse.from(m,
                        attachmentsByMessage.getOrDefault(m.getId(), List.of()),
                        reactionsByMessage.getOrDefault(m.getId(), List.of()),
                        null));
        return ResponseEntity.ok(page);
    }

    private Map<String, List<AttachmentInfo>> buildAttachmentMap(
            List<ChatMessage> messages, String tenantId) {
        if (messages.isEmpty()) {
            return Map.of();
        }
        Set<String> messageIds = messages.stream()
                .map(ChatMessage::getId)
                .collect(Collectors.toSet());

        List<MessageAttachment> allAttachments =
                attachmentRepository.findAllByIdMessageIdInOrderByDisplayOrderAsc(
                        messageIds, PageRequest.of(0, 5_000));
        if (allAttachments.isEmpty()) {
            return Map.of();
        }

        Set<String> fileIds = allAttachments.stream()
                .map(MessageAttachment::getFileId)
                .collect(Collectors.toSet());
        Map<String, FileUpload> filesById = fileUploadRepository
                .findAllByIdInAndTenantIdAndStatus(fileIds, tenantId,
                        FileUploadStatus.READY)
                .stream()
                .collect(Collectors.toMap(FileUpload::getId, f -> f,
                        (a, b) -> a));

        Map<String, List<AttachmentInfo>> result = new HashMap<>();
        for (MessageAttachment ma : allAttachments) {
            FileUpload file = filesById.get(ma.getFileId());
            if (file == null) continue;
            result.computeIfAbsent(ma.getMessageId(),
                            k -> new ArrayList<>())
                    .add(new AttachmentInfo(
                            file.getId(),
                            file.getOriginalFilename(),
                            file.getFileSize(),
                            file.getContentType()));
        }
        return result;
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

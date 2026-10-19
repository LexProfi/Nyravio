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
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/threads/{threadId}/messages")
public class MessageController {

    private final MessageService messageService;
    private final MessageAttachmentRepository attachmentRepository;
    private final FileUploadRepository fileUploadRepository;

    public MessageController(MessageService messageService,
                             MessageAttachmentRepository attachmentRepository,
                             FileUploadRepository fileUploadRepository) {
        this.messageService = messageService;
        this.attachmentRepository = attachmentRepository;
        this.fileUploadRepository = fileUploadRepository;
    }

    @PostMapping
    public ResponseEntity<MessageResponse> create(
            @PathVariable String threadId,
            @Valid @RequestBody CreateMessageRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatMessage message = messageService.createMessage(
                threadId, claims.tenantId(), claims.subject(),
                body.role(), body.content(), body.contentType(),
                body.toolCalls(), body.toolCallId(),
                body.parentMessageId(), body.tokenCount(),
                body.modelId(), body.finishReason(), body.metadata());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(MessageResponse.from(message));
    }

    @GetMapping
    public ResponseEntity<Page<MessageResponse>> list(
            @PathVariable String threadId,
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        Page<ChatMessage> messagePage = messageService
                .listMessages(threadId, claims.tenantId(),
                        claims.subject(), pageable);

        Map<String, List<AttachmentInfo>> attachmentsByMessage =
                buildAttachmentMap(messagePage.getContent(),
                        claims.tenantId());

        Page<MessageResponse> page = messagePage.map(m ->
                MessageResponse.from(m,
                        attachmentsByMessage.getOrDefault(
                                m.getId(), List.of())));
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
                attachmentRepository.findAllByIdMessageIdInOrderByDisplayOrderAsc(messageIds);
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

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

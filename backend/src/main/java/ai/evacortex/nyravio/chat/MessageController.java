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
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/threads/{threadId}/messages")
public class MessageController {

    private final MessageService messageService;
    private final ReactionService reactionService;
    private final FeedbackService feedbackService;
    private final MessageAttachmentRepository attachmentRepository;
    private final FileUploadRepository fileUploadRepository;

    public MessageController(MessageService messageService,
                             ReactionService reactionService,
                             FeedbackService feedbackService,
                             MessageAttachmentRepository attachmentRepository,
                             FileUploadRepository fileUploadRepository) {
        this.messageService = messageService;
        this.reactionService = reactionService;
        this.feedbackService = feedbackService;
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
        // Only the trusted server-side LLM lifecycle may create assistant,
        // system and tool messages. Otherwise the chat history can be forged.
        if (body.role() != MessageRole.USER || body.toolCalls() != null
                || body.toolCallId() != null || body.parentMessageId() != null
                || body.tokenCount() != null || body.modelId() != null
                || body.finishReason() != null || body.metadata() != null) {
            return ResponseEntity.badRequest().build();
        }
        ChatMessage message = messageService.createManualUserMessage(
                threadId, claims.tenantId(), claims.subject(),
                body.content(), body.contentType());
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

        Set<String> messageIds = messagePage.getContent().stream()
                .map(ChatMessage::getId)
                .collect(Collectors.toSet());

        Map<String, List<AttachmentInfo>> attachmentsByMessage =
                buildAttachmentMap(messagePage.getContent(),
                        claims.tenantId());

        Map<String, List<ReactionResponse>> reactionsByMessage =
                reactionService.batchLoadReactions(messageIds);

        Map<String, FeedbackResponse> feedbackByMessage =
                feedbackService.batchLoadFeedbackForUser(
                        messageIds, claims.subject());

        Page<MessageResponse> page = messagePage.map(m ->
                MessageResponse.from(m,
                        attachmentsByMessage.getOrDefault(m.getId(), List.of()),
                        reactionsByMessage.getOrDefault(m.getId(), List.of()),
                        feedbackByMessage.get(m.getId())));
        return ResponseEntity.ok(page);
    }

    @PutMapping("/{messageId}")
    public ResponseEntity<MessageResponse> edit(
            @PathVariable String threadId,
            @PathVariable String messageId,
            @Valid @RequestBody EditMessageRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatMessage message = messageService.editMessage(
                claims.tenantId(), claims.subject(),
                threadId, messageId, body.content());
        return ResponseEntity.ok(MessageResponse.from(message));
    }

    @PatchMapping("/{messageId}")
    public ResponseEntity<MessageResponse> patch(
            @PathVariable String threadId,
            @PathVariable String messageId,
            @Valid @RequestBody EditMessageRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ChatMessage message = messageService.patchContent(
                claims.tenantId(), claims.subject(),
                threadId, messageId, body.content());
        return ResponseEntity.ok(MessageResponse.from(message));
    }

    @GetMapping("/{messageId}/siblings")
    public ResponseEntity<List<MessageResponse>> siblings(
            @PathVariable String threadId,
            @PathVariable String messageId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<ChatMessage> siblings = messageService.getSiblingsOf(
                claims.tenantId(), claims.subject(),
                threadId, messageId);
        List<MessageResponse> responses = siblings.stream()
                .map(MessageResponse::from)
                .toList();
        return ResponseEntity.ok(responses);
    }

    @PostMapping("/{messageId}/activate")
    public ResponseEntity<Void> activateBranch(
            @PathVariable String threadId,
            @PathVariable String messageId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        messageService.activateBranch(
                claims.tenantId(), claims.subject(),
                threadId, messageId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/{messageId}/versions")
    public ResponseEntity<List<MessageVersionResponse>> versions(
            @PathVariable String threadId,
            @PathVariable String messageId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        List<MessageVersionResponse> versions = messageService.getMessageVersions(
                claims.tenantId(), claims.subject(),
                threadId, messageId);
        return ResponseEntity.ok(versions);
    }

    @PostMapping("/{messageId}/reactions")
    public ResponseEntity<ReactionResponse> addReaction(
            @PathVariable String threadId,
            @PathVariable String messageId,
            @Valid @RequestBody AddReactionRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        ReactionResponse reaction = reactionService.addReaction(
                claims.tenantId(), claims.subject(),
                messageId, body.emoji());
        return ResponseEntity.status(HttpStatus.CREATED).body(reaction);
    }

    @DeleteMapping("/{messageId}/reactions/{emoji}")
    public ResponseEntity<Void> removeReaction(
            @PathVariable String threadId,
            @PathVariable String messageId,
            @PathVariable String emoji,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        reactionService.removeReaction(
                claims.tenantId(), claims.subject(),
                messageId, emoji);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{messageId}/feedback")
    public ResponseEntity<FeedbackResponse> submitFeedback(
            @PathVariable String threadId,
            @PathVariable String messageId,
            @Valid @RequestBody SubmitFeedbackRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        FeedbackResponse feedback = feedbackService.submitFeedback(
                claims.tenantId(), claims.subject(),
                messageId, body.rating(), body.comment());
        return ResponseEntity.ok(feedback);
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

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

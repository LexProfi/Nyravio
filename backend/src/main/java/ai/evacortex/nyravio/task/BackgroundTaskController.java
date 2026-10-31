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
package ai.evacortex.nyravio.task;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/tasks")
public class BackgroundTaskController {

    private final BackgroundTaskService backgroundTaskService;
    private final MessageRepository messageRepository;
    private final ThreadService threadService;

    public BackgroundTaskController(BackgroundTaskService backgroundTaskService,
                                    MessageRepository messageRepository,
                                    ThreadService threadService) {
        this.backgroundTaskService = backgroundTaskService;
        this.messageRepository = messageRepository;
        this.threadService = threadService;
    }

    @PostMapping("/emoji-reaction")
    public ResponseEntity<EmojiReactionResponse> generateEmojiReaction(
            @Valid @RequestBody EmojiReactionRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        ChatMessage message = messageRepository.findById(body.messageId())
                .filter(m -> m.getTenantId().equals(claims.tenantId()))
                .orElse(null);
        if (message == null) {
            return ResponseEntity.notFound().build();
        }

        ChatThread thread = threadService.getThread(
                message.getThreadId(), claims.tenantId(), claims.subject());

        String emoji = backgroundTaskService.generateEmojiReaction(
                message.getContent(), claims.tenantId(),
                thread.getModelId());

        return ResponseEntity.ok(new EmojiReactionResponse(emoji));
    }

    @PostMapping("/autocomplete")
    public ResponseEntity<AutocompleteResponse> generateAutocomplete(
            @Valid @RequestBody AutocompleteRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        String continuation = backgroundTaskService.generateAutocomplete(
                body.input(), claims.tenantId(), null);

        return ResponseEntity.ok(new AutocompleteResponse(continuation));
    }

    @GetMapping("/autocomplete/enabled")
    public ResponseEntity<AutocompleteEnabledResponse> isAutocompleteEnabled(
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        boolean enabled = backgroundTaskService.isAutocompleteEnabled();
        return ResponseEntity.ok(new AutocompleteEnabledResponse(enabled));
    }

    @PostMapping("/image-prompt")
    public ResponseEntity<ImagePromptResponse> generateImagePrompt(
            @Valid @RequestBody ImagePromptRequest body,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        String prompt = backgroundTaskService.generateImagePrompt(
                body.description(), claims.tenantId(), null);

        return ResponseEntity.ok(new ImagePromptResponse(prompt));
    }

    private TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

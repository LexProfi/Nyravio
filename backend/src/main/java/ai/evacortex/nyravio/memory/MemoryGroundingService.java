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
package ai.evacortex.nyravio.memory;

import ai.evacortex.nyravio.chat.ChatMessage;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.MessageRepository;
import ai.evacortex.nyravio.chat.MessageRole;
import ai.evacortex.nyravio.chat.ThreadRepository;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Validates that a prepared user message is a legitimate authoritative source
 * for grounding a memory fact.
 *
 * <p>Runs in its own short read-only transaction, separate from the write
 * transaction in {@link PersonalMemoryService}. This ensures grounding
 * verification does not hold write locks during validation.</p>
 *
 * <p>When fact content is provided, the service computes a heuristic content
 * relevance score based on normalized token overlap between the fact and the
 * source message. This is a probabilistic filter — not a semantic proof —
 * designed to catch obvious misattributions where the fact has no relation to
 * what the user actually said.</p>
 */
@Service
public class MemoryGroundingService {

    /**
     * Minimum fraction of meaningful fact tokens that must appear in the source
     * message for the extraction to be considered content-relevant. This is a
     * heuristic threshold, not a semantic proof. Extractions below this
     * threshold are stored with ASSISTANT origin rather than USER origin.
     */
    public static final float CONTENT_RELEVANCE_THRESHOLD = 0.4f;

    private static final Set<String> STOP_WORDS = Set.of(
            "the", "a", "an", "is", "are", "was", "were", "be", "been", "being",
            "have", "has", "had", "do", "does", "did", "will", "would", "could",
            "should", "may", "might", "shall", "can", "must",
            "i", "me", "my", "we", "our", "you", "your", "he", "she", "it",
            "they", "them", "their", "this", "that", "these", "those",
            "and", "or", "but", "if", "then", "so", "not", "no",
            "in", "on", "at", "to", "for", "of", "with", "by", "from",
            "up", "out", "about", "into", "over", "after",
            "user", "users");

    private final MessageRepository messageRepository;
    private final ThreadRepository threadRepository;

    public MemoryGroundingService(MessageRepository messageRepository,
                                   ThreadRepository threadRepository) {
        this.messageRepository = messageRepository;
        this.threadRepository = threadRepository;
    }

    /**
     * Result of grounding verification.
     */
    public record GroundingResult(boolean valid, String reason,
                                   String sourceMessageId, String sourceMessageRole,
                                   Float contentRelevance,
                                   Integer sourceMessageRevision) {

        public static final GroundingResult SKIPPED =
                new GroundingResult(true, null, null, null, null, null);

        public static GroundingResult valid(String messageId, String role,
                                             Integer revision) {
            return new GroundingResult(true, null, messageId, role, null, revision);
        }

        public static GroundingResult validWithRelevance(
                String messageId, String role, float relevance,
                Integer revision) {
            return new GroundingResult(true, null, messageId, role, relevance,
                    revision);
        }

        public static GroundingResult failed(String reason) {
            return new GroundingResult(false, reason, null, null, null, null);
        }
    }

    /**
     * Structural-only verification (no semantic content check).
     */
    @Transactional(readOnly = true)
    public GroundingResult verifySource(String preparedUserMessageId,
                                         String tenantId,
                                         String userId,
                                         String conversationId) {
        return verifySource(preparedUserMessageId, tenantId, userId,
                conversationId, null);
    }

    /**
     * Verifies that the given prepared user message ID refers to a valid
     * authoritative source for memory fact grounding.
     *
     * <p>When {@code factContent} is provided and the source message has text
     * content, computes a heuristic content relevance score. The score is
     * returned in the result but does not affect the structural validity
     * gate — a structurally valid source with low relevance still returns
     * {@code valid=true}, leaving the caller to decide how to use the
     * relevance signal.</p>
     *
     * @param preparedUserMessageId the message ID to verify (nullable)
     * @param tenantId              tenant isolation key
     * @param userId                the user who should own the conversation
     * @param conversationId        the current conversation thread (nullable)
     * @param factContent           the fact text for semantic relevance check (nullable)
     * @return grounding result — {@code SKIPPED} if no message ID provided,
     *         {@code valid/validWithRelevance} if structural checks pass,
     *         {@code failed} with reason otherwise
     */
    @Transactional(readOnly = true)
    public GroundingResult verifySource(String preparedUserMessageId,
                                         String tenantId,
                                         String userId,
                                         String conversationId,
                                         String factContent) {
        if (preparedUserMessageId == null || preparedUserMessageId.isBlank()) {
            return GroundingResult.SKIPPED;
        }

        Optional<ChatMessage> messageOpt =
                messageRepository.findByIdAndTenantId(preparedUserMessageId, tenantId);
        if (messageOpt.isEmpty()) {
            return GroundingResult.failed("source message not found");
        }

        ChatMessage message = messageOpt.get();

        if (message.getRole() != MessageRole.USER
                && message.getRole() != MessageRole.ASSISTANT) {
            return GroundingResult.failed(
                    "source message role not eligible for extraction");
        }

        if (message.isTruncated()) {
            return GroundingResult.failed("source message is on a truncated branch");
        }

        Optional<ChatThread> threadOpt =
                threadRepository.findByIdAndTenantId(message.getThreadId(), tenantId);
        if (threadOpt.isEmpty()) {
            return GroundingResult.failed("source message thread not found");
        }

        ChatThread thread = threadOpt.get();
        if (!thread.getOwnerId().equals(userId)) {
            return GroundingResult.failed(
                    "source message belongs to a different user's conversation");
        }

        if (conversationId != null
                && !message.getThreadId().equals(conversationId)) {
            return GroundingResult.failed(
                    "source message is from a different conversation");
        }

        String role = message.getRole().name().toLowerCase(java.util.Locale.ROOT);
        Integer revision = message.getEditCount();

        if (factContent != null && !factContent.isBlank()) {
            String sourceContent = message.getContent();
            if (sourceContent != null && !sourceContent.isBlank()) {
                float relevance = computeContentRelevance(factContent, sourceContent);
                return GroundingResult.validWithRelevance(
                        preparedUserMessageId, role, relevance, revision);
            }
        }

        return GroundingResult.valid(preparedUserMessageId, role, revision);
    }

    /**
     * Computes a heuristic content relevance score between a fact and its
     * source message, based on normalized token overlap.
     *
     * <p>This is a probabilistic filter designed to catch obvious
     * misattributions. It is not a proof of semantic derivability — it cannot
     * detect paraphrase, negation inversion, or conditional/hypothetical
     * reinterpretation. The caller should not treat this score as a semantic
     * guarantee.</p>
     *
     * @return overlap ratio in [0.0, 1.0]; 0.0 if no meaningful fact tokens
     */
    static float computeContentRelevance(String factText, String sourceText) {
        Set<String> factTokens = tokenize(factText);
        Set<String> sourceTokens = tokenize(sourceText);

        if (factTokens.isEmpty()) {
            return 0.0f;
        }

        long overlap = factTokens.stream()
                .filter(sourceTokens::contains)
                .count();

        return (float) overlap / factTokens.size();
    }

    /**
     * Tokenizes text into normalized, meaningful words: lowercase, punctuation
     * stripped, very short tokens and stop words removed.
     */
    static Set<String> tokenize(String text) {
        return Arrays.stream(
                text.toLowerCase(Locale.ROOT)
                        .replaceAll("[^\\p{L}\\p{N}\\s]", " ")
                        .split("\\s+"))
                .filter(t -> t.length() > 2)
                .filter(t -> !STOP_WORDS.contains(t))
                .collect(Collectors.toSet());
    }
}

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
package ai.evacortex.nyravio;

import ai.evacortex.nyravio.chat.*;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.*;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.mock.web.MockHttpServletRequest;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.*;

class SharedThreadPostgresTest extends PostgresIntegrationTestBase {
    @Autowired SharedThreadController shared;
    @Autowired ai.evacortex.nyravio.tool.ResponseContextController contexts;
    @Autowired ai.evacortex.nyravio.preferences.ConversationSearchConsent consent;
    @Autowired MessageController privateMessages;
    @Autowired ThreadService service;
    @Autowired MessageService messages;
    @Autowired ReactionService reactions;
    @Autowired MessageRepository records;
    @Autowired MessageAttachmentRepository attachments;
    @Autowired FileUploadRepository files;
    @Autowired ThreadRepository threads;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired ObjectMapper mapper;

    private final String tenant = "share-" + UUID.randomUUID();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private String owner;
    private String thread;

    private String createOwner(String id) {
        tenants.save(new Tenant(id, "Shared chat"));
        return users.save(new User(id, "owner@example.test", "Owner", "unused", Role.USER)).getId();
    }

    @BeforeEach
    void setUp() {
        TenantContext.set(tenant);
        owner = createOwner(tenant);
        var chat = new ChatThread(tenant, owner, "Public title", null, null, null);
        chat.setSystemPromptOverride("internal prompt");
        chat.setModelId("private-model");
        thread = threads.save(chat).getId();
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private ChatMessage question() {
        return messages.createMessage(thread, tenant, owner, MessageRole.USER, "Question",
                null, null, null, null, null, null, null, null);
    }

    @Test
    void anonymousPagesUsePublishedTenantAndExcludeExecutionDetailsAndInactiveMessages() {
        var first = question();
        var empty = new ChatMessage(thread, tenant, MessageRole.ASSISTANT, null, "text");
        empty.setToolCalls("[]");
        records.save(empty);
        var hidden = question();
        hidden.setTruncated(true);
        records.save(hidden);
        records.save(new ChatMessage(thread, tenant, MessageRole.SYSTEM, "internal prompt", "text"));
        records.save(new ChatMessage(thread, tenant, MessageRole.TOOL, "private output", "text"));
        var last = messages.createMessage(thread, tenant, owner, MessageRole.ASSISTANT, "Answer",
                null, "[{\"id\":\"private-call\"}]", "private-call", first.getId(), 4,
                "private-model", "stop", "{\"private\":true}");
        var key = service.generateShareId(tenant, owner, thread);
        TenantContext.clear();
        var published = shared.getSharedThread(key, request).getBody();
        assertThat(published.id()).isEqualTo(thread);
        assertThat(published.title()).isEqualTo("Public title");
        assertThat(mapper.writeValueAsString(published)).doesNotContain(owner, tenant, "internal prompt",
                "private-model", "ownerId", "modelId", "systemPromptOverride", "memoryExtractionEnabled");
        TenantContext.clear();
        request.addHeader("X-Tenant-Id", "unrelated");
        var page = shared.getSharedMessages(key, PageRequest.of(0, 1), request).getBody();
        assertThat(TenantContext.get()).isEqualTo(tenant);
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).extracting(SharedMessageResponse::id).containsExactly(first.getId());
        var second = shared.getSharedMessages(key, PageRequest.of(1, 1), request).getBody();
        assertThat(second.getContent()).singleElement().satisfies(answer -> {
            assertThat(answer.id()).isEqualTo(last.getId());
            assertThat(answer.content()).isEqualTo("Answer");
            assertThat(answer.parentMessageId()).isEqualTo(first.getId());
            assertThat(answer.feedback()).isNull();
            assertThat(mapper.writeValueAsString(answer)).doesNotContain("toolCalls", "toolCallId", "metadata",
                    "modelId", "private", owner, tenant);
        });
        var newest = PageRequest.of(0, 500, Sort.Direction.DESC, "createdAt");
        var reverse = shared.getSharedMessages(key, newest, request).getBody();
        assertThat(reverse.getSize()).isEqualTo(50);
        assertThat(reverse.getContent()).extracting(SharedMessageResponse::id)
                .containsExactly(last.getId(), first.getId());
        assertThat(shared.getSharedMessages(key, PageRequest.of(2, 1), request).getBody().getContent()).isEmpty();
        assertThatThrownBy(() -> messages.listSharedMessagesByThreadId(thread, "unrelated", newest))
                .isInstanceOf(ThreadNotFoundException.class);
    }

    @Test
    void alreadyPublishedAnswersNeverExposePrivateLocatorsOrNewContext() {
        var first = question();
        var key = service.generateShareId(tenant, owner, thread);
        String path = "/api/corpora/citations/ownerPrivate.source";
        var answer = messages.createMessage(thread, tenant, owner, MessageRole.ASSISTANT,
                "Plan [Document source](" + path + ")", null, null, null, first.getId(), 4, null, "stop",
                "{\"provenance\":{},\"privateReferences\":{\"project\":\"secretProject\"}}");
        assertThat(MessageResponse.from(answer).metadata()).doesNotContain("secretProject");
        var page = shared.getSharedMessages(key, PageRequest.of(0, 10), request).getBody();
        assertThat(mapper.writeValueAsString(page.getContent())).contains("Plan")
                .doesNotContain("ownerPrivate", "secretProject", "provenance", "privateReferences");
        assertThat(records.findById(answer.getId()).orElseThrow().getContent()).contains(path);
    }

    @Test
    void conversationAnchorsRequireCurrentConsentAndTheOriginalMessageRevision() {
        var other = threads.save(new ChatThread(tenant, owner, "Origin", null, null, null));
        var source = messages.createMessage(other.getId(), tenant, owner, MessageRole.USER, "Private fact",
                null, null, null, null, null, null, null, null);
        var excluded = messages.createMessage(other.getId(), tenant, owner, MessageRole.USER, "Excluded",
                null, null, null, source.getId(), null, null, null, null);
        String refs = """
                {"privateReferences":{"project":null,"documents":[],"conversations":[
                  {"message":"%s","revision":0,"rounds":[1]}, {"message":"%s","revision":0,"rounds":[]}]}}
                """.formatted(source.getId(), excluded.getId());
        var answer = messages.createMessage(thread, tenant, owner, MessageRole.ASSISTANT, "Result",
                null, null, null, question().getId(), null, null, "stop", refs);
        assertThat(contexts.inspect(thread, answer.getId(), request).getStatusCode().value()).isEqualTo(401);
        request.setAttribute("tokenClaims", new TokenClaims(owner, tenant, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(), Instant.now().plusSeconds(300)));
        consent.update(tenant, owner, true);
        var context = contexts.inspect(thread, answer.getId(), request).getBody();
        assertThat(context.conversations()).singleElement().satisfies(c -> {
            assertThat(c.messageId()).isEqualTo(source.getId());
            assertThat(c.threadId()).isEqualTo(other.getId());
            assertThat(c.title()).isEqualTo("Origin");
        });
        assertThat(mapper.writeValueAsString(context)).doesNotContain("Private fact");
        consent.update(tenant, owner, false);
        assertThat(contexts.inspect(thread, answer.getId(), request).getBody().conversations()).isEmpty();
        consent.update(tenant, owner, true);
        source.setEditCount(1);
        records.saveAndFlush(source);
        assertThat(contexts.inspect(thread, answer.getId(), request).getBody().conversations()).isEmpty();
    }

    private FileUpload file(String scope, String user, String name) {
        String id = UUID.randomUUID().toString();
        return new FileUpload(id, scope, user, name, "private/" + id, 42, "text/plain");
    }

    @Test
    void onlyReadyLocalAttachmentsAppearInDisplayOrderOnTheirOwnPage() {
        var first = question();
        question();
        var one = files.save(file(tenant, owner, "first.txt"));
        var two = files.save(file(tenant, owner, "second.txt"));
        var deleted = file(tenant, owner, "deleted.txt");
        deleted.markDeleted();
        files.save(deleted);
        String other = "other-" + UUID.randomUUID();
        var foreign = files.save(file(other, createOwner(other), "foreign.txt"));
        attachments.save(new MessageAttachment(first.getId(), two.getId(), 3));
        attachments.save(new MessageAttachment(first.getId(), foreign.getId(), 1));
        attachments.save(new MessageAttachment(first.getId(), one.getId(), 0));
        attachments.save(new MessageAttachment(first.getId(), deleted.getId(), 2));
        reactions.addReaction(tenant, owner, first.getId(), "👍");
        var authenticated = new MockHttpServletRequest();
        authenticated.setAttribute("tokenClaims", new TokenClaims(owner, tenant, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(), Instant.now().plusSeconds(300)));
        var privatePage = privateMessages.list(thread, PageRequest.of(0, 2), null, authenticated).getBody();
        var privateMessage = privatePage.getContent().getFirst();
        assertThat(privateMessage.reactions()).extracting(ReactionResponse::userId).containsExactly(owner);
        assertThat(privatePage.getContent().getLast().attachments()).isEmpty();
        authenticated.setAttribute("tokenClaims", new TokenClaims("other", tenant, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(), Instant.now().plusSeconds(300)));
        assertThatThrownBy(() -> privateMessages.list(thread, PageRequest.of(0, 2), null, authenticated))
                .isInstanceOf(ThreadNotFoundException.class);

        var key = service.generateShareId(tenant, owner, thread);
        var result = shared.getSharedMessages(key, PageRequest.of(0, 1), request).getBody().getContent().getFirst();
        assertThat(privateMessage.attachments()).isEqualTo(result.attachments());
        assertThat(result.attachments()).containsExactly(
                new AttachmentInfo(one.getId(), "first.txt", 42, "text/plain"),
                new AttachmentInfo(two.getId(), "second.txt", 42, "text/plain"));
        assertThat(mapper.writeValueAsString(result.attachments())).doesNotContain("private/", "storagePath", owner);
        assertThat(result.reactions()).extracting(SharedReactionResponse::emoji).containsExactly("👍");
        var next = shared.getSharedMessages(key, PageRequest.of(1, 1), request).getBody().getContent().getFirst();
        assertThat(next.attachments()).isEmpty();
        assertThat(next.reactions()).isEmpty();
    }

    private void inaccessible(String key) {
        assertThatThrownBy(() -> shared.getSharedThread(key, request)).isInstanceOf(ThreadNotFoundException.class);
        assertThatThrownBy(() -> shared.getSharedMessages(key, PageRequest.of(0, 10), request))
                .isInstanceOf(ThreadNotFoundException.class);
    }

    @Test
    void unavailableLinksDenyBothMetadataAndMessages() {
        inaccessible(UUID.randomUUID().toString());
        assertThatThrownBy(() -> service.generateShareId(tenant, "stranger", thread))
                .isInstanceOf(ThreadNotFoundException.class);
        inaccessible(service.generateShareId(tenant, owner, thread, Duration.ofDays(-1)));
        var revoked = service.generateShareId(tenant, owner, thread);
        service.revokeShareId(tenant, owner, thread);
        inaccessible(revoked);
        var deleted = service.generateShareId(tenant, owner, thread);
        service.permanentDeleteThread(tenant, owner, thread);
        inaccessible(deleted);
    }

    @Test
    void serializedSharedReactionsExposeOnlyEmoji() {
        var first = question();
        var reaction = reactions.addReaction(tenant, owner, first.getId(), "👍");
        assertThat(reaction.userId()).isEqualTo(owner);
        var key = service.generateShareId(tenant, owner, thread);
        TenantContext.clear();
        var page = shared.getSharedMessages(key, PageRequest.of(0, 10), request).getBody();
        var json = mapper.writeValueAsString(page);
        assertThat(json).doesNotContain(owner, reaction.id(), "userId", "ownerId");
        var item = mapper.readTree(json).path("content").get(0);
        assertThat((Object) item.path("reactions")).isEqualTo(mapper.readTree("[{\"emoji\":\"👍\"}]"));
        assertThat(item.path("feedback").isNull() || item.path("feedback").isMissingNode()).isTrue();
    }
}

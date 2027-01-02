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

    private static final java.util.concurrent.atomic.AtomicInteger CLIENTS = new java.util.concurrent.atomic.AtomicInteger();
    private final String tenant = "share-" + UUID.randomUUID();
    private final MockHttpServletRequest request = new MockHttpServletRequest();
    private String owner;
    private String thread;

    private String createOwner(String id) {
        tenants.save(new Tenant(id, "Shared chat"));
        return users.save(new User(id, "owner@example.test", "Owner", "unused", Role.USER)).getId();
    }

    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired ai.evacortex.nyravio.chat.SharingService sharing;

    @Test
    void staleSharingDraftCannotRevokePublishedLinks() {
        var base = sharing.policy(tenant);
        var link = publish(owner, 1);
        var next = sharing.configure(tenant, owner, true, 48, base.revision());
        assertThatThrownBy(() -> sharing.configure(tenant, owner, false, 24, base.revision()))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        assertThat(sharing.policy(tenant)).isEqualTo(next);
        assertThat(sharing.state(tenant, owner, thread).publicationId()).isNotNull();
        sharing.configure(tenant, owner, false, 24, next.revision());
        inaccessible(link);
    }

    @Test
    void directCreationRequiresReview() {
        question();
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.CREATE,
                1, null, null)).isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        assertThat(sharing.state(tenant, owner, thread).publicationId()).isNull();
    }

    @Test
    void fixedClockCannotMixSnapshotPages() {
        var clock = org.springframework.test.util.ReflectionTestUtils.getField(sharing, "clock");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(sharing, "clock",
                    java.time.Clock.fixed(Instant.parse("2031-03-30T00:30:00Z"), java.time.ZoneOffset.UTC));
            var first = question();
            var key = publish(owner, 1);
            var id = sharing.state(tenant, owner, thread).publicationId();
            var prior = shared.getSharedThread(key, request).getBody();
            request.addHeader("X-Snapshot-Revision", prior.snapshotRevision());
            shared.view(key, PageRequest.of(1, 1), request);
            first.setContent("Changed");
            records.save(first);
            var review = sharing.review(tenant, owner, thread, id, 0, false);
            sharing.change(tenant, owner, thread, SharingService.Action.UPDATE, null, id, 0L, false, review.confirmation());
            assertThat(shared.getSharedThread(key, request).getBody().updatedAt()).isEqualTo(prior.updatedAt());
            assertThatThrownBy(() -> shared.view(key, PageRequest.of(1, 1), request))
                    .isInstanceOf(ThreadNotFoundException.class);
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(sharing, "clock", clock);
        }
    }
    private String publish(String actor, Integer hours) {
        return create(tenant, actor, thread, hours, false).shareId();
    }

    private SharingService.State create(String workspace, String actor, String chat, Integer hours, boolean canvas) {
        long revision = sharing.policy(workspace).revision();
        var review = sharing.review(workspace, actor, chat, null, revision, canvas, hours);
        return sharing.change(workspace, actor, chat, SharingService.Action.CREATE,
                hours, null, revision, canvas, review.confirmation());
    }

    @Test
    void creationApprovalIsBoundToSelectionLifetimeAndPublicationLifecycle() {
        var first = question();
        var draft = sharing.review(tenant, owner, thread, null, 0L, false, 12);
        assertThat(draft.changes()).singleElement().satisfies(c -> {
            assertThat(c.status()).isEqualTo("Added");
            assertThat(c.after().content()).isEqualTo("Question");
        });
        assertThat(sharing.state(tenant, owner, thread).publicationId()).isNull();
        for (Integer hours : java.util.Arrays.asList(null, 24)) {
            assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.CREATE,
                    hours, null, 0L, false, draft.confirmation()))
                    .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        }
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.CREATE,
                12, null, 0L, true, draft.confirmation()))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        first.setContent("Private revision");
        records.save(first);
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.CREATE,
                12, null, 0L, false, draft.confirmation()))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        assertThat(sharing.state(tenant, owner, thread).publicationId()).isNull();
        var next = sharing.review(tenant, owner, thread, null, 0L, false, 12);
        sharing.change(tenant, owner, thread, SharingService.Action.CREATE, 12, null, 0L, false, next.confirmation());
        sharing.revoke(tenant, owner, thread);
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.CREATE,
                12, null, 0L, false, next.confirmation()))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
    }

    @Test
    void credentialsStayOutOfLogsAuditAndPublicResponses() {
        var logger = (ch.qos.logback.classic.Logger) org.slf4j.LoggerFactory.getLogger(ThreadService.class);
        var capture = new ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>();
        boolean additive = logger.isAdditive();
        logger.setAdditive(false);
        capture.start();
        logger.addAppender(capture);
        try {
            var key = publish(owner, null);
            var response = mapper.writeValueAsString(shared.getSharedThread(key, request).getBody());
            org.junit.jupiter.api.Assertions.assertAll(
                    () -> assertThat(capture.list.stream().anyMatch(log -> log.getFormattedMessage().contains(key))).isFalse(),
                    () -> assertThat(response.contains(key)).isFalse(),
                    () -> assertThat(jdbc.queryForObject("select count(*) from audit_log where tenant_id=? and details like ?",
                            Integer.class, tenant, "%" + key + "%")).isZero(),
                    () -> assertThat(jdbc.queryForObject("select count(*) from audit_log where tenant_id=? and action='THREAD_SHARED'",
                            Integer.class, tenant)).isOne());
        } finally {
            logger.detachAppender(capture);
            logger.setAdditive(additive);
            capture.stop();
        }
    }

    @Test
    void implicitExpiryIsSevenDaysAndZeroIsInvalid() {
        var start = Instant.now();
        publish(owner, null);
        var expiry = threads.findById(thread).orElseThrow().getShareExpiresAt();
        assertThat(expiry).isBetween(start.plus(Duration.ofDays(7)).minusMillis(1), Instant.now().plus(Duration.ofDays(7)));
        assertThatThrownBy(() -> publish(owner, 0))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void disabledOwnerStopsAnonymousReads() {
        String key = publish(owner, null);
        jdbc.update("update users set enabled=false where id=?", owner);
        inaccessible(key);
    }

    @BeforeEach
    void setUp() {
        request.setRemoteAddr("2001:db8::" + Integer.toHexString(CLIENTS.incrementAndGet()));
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
        var key = publish(owner, null);
        TenantContext.clear();
        var published = shared.getSharedThread(key, request).getBody();
        assertThat(mapper.writeValueAsString(published)).doesNotContain(thread, "shareId");
        assertThat(published.title()).isEqualTo("Public title");
        assertThat(mapper.writeValueAsString(published)).doesNotContain(owner, tenant, "internal prompt",
                "private-model", "ownerId", "modelId", "systemPromptOverride", "memoryExtractionEnabled");
        TenantContext.clear();
        request.addHeader("X-Tenant-Id", "unrelated");
        var page = shared.getSharedMessages(key, PageRequest.of(0, 1), request).getBody();
        assertThat(TenantContext.get()).isEqualTo(tenant);
        assertThat(page.getTotalElements()).isEqualTo(2);
        assertThat(page.getContent()).extracting(SharedMessageResponse::content).containsExactly("Question");
        request.addHeader("X-Snapshot-Revision", published.snapshotRevision());
        var second = shared.getSharedMessages(key, PageRequest.of(1, 1), request).getBody();
        assertThat(second.getContent()).singleElement().satisfies(answer -> {
            assertThat(mapper.writeValueAsString(answer)).doesNotContain(first.getId(), last.getId(), thread);
            assertThat(answer.content()).isEqualTo("Answer");
            assertThat(mapper.writeValueAsString(answer)).doesNotContain("parentMessageId", "feedback");
            assertThat(mapper.writeValueAsString(answer)).doesNotContain("toolCalls", "toolCallId", "metadata",
                    "modelId", "private", owner, tenant);
        });
        var newest = PageRequest.of(0, 500, Sort.Direction.DESC, "createdAt");
        var reverse = shared.getSharedMessages(key, newest, request).getBody();
        assertThat(reverse.getSize()).isEqualTo(50);
        assertThat(reverse.getContent()).extracting(SharedMessageResponse::content)
                .containsExactly("Answer", "Question");
        assertThat(shared.getSharedMessages(key, PageRequest.of(2, 1), request).getBody().getContent()).isEmpty();
        TenantContext.set("unrelated");
        assertThatThrownBy(() -> shared.getSharedMessages(key, newest, request))
                .isInstanceOf(ThreadNotFoundException.class);
    }

    @Test
    void alreadyPublishedAnswersNeverExposePrivateLocatorsOrNewContext() {
        var first = question();
        String path = "/api/corpora/citations/ownerPrivate.source";
        var answer = messages.createMessage(thread, tenant, owner, MessageRole.ASSISTANT,
                "Plan [Document source](" + path + ")", null, null, null, first.getId(), 4, null, "stop",
                "{\"provenance\":{},\"privateReferences\":{\"project\":\"secretProject\"}}");
        var key = publish(owner, null);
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

        var key = publish(owner, null);
        var result = shared.getSharedMessages(key, PageRequest.of(0, 1), request).getBody().getContent().getFirst();
        assertThat(privateMessage.attachments()).containsExactly(
                new AttachmentInfo(one.getId(), "first.txt", 42, "text/plain"),
                new AttachmentInfo(two.getId(), "second.txt", 42, "text/plain"));
        assertThat(mapper.writeValueAsString(result)).doesNotContain("attachments", "first.txt", "second.txt", "private/", "storagePath", owner);
        assertThat(result.reactions()).extracting(SharedReactionResponse::emoji).containsExactly("👍");
        request.addHeader("X-Snapshot-Revision", shared.getSharedThread(key, request).getBody().snapshotRevision());
        var next = shared.getSharedMessages(key, PageRequest.of(1, 1), request).getBody().getContent().getFirst();
        assertThat(mapper.writeValueAsString(next)).doesNotContain("attachments");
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
        assertThatThrownBy(() -> publish("stranger", null))
                .isInstanceOf(ThreadNotFoundException.class);
        assertThatThrownBy(() -> publish(owner, -24)).isInstanceOf(IllegalArgumentException.class);
        var revoked = publish(owner, null);
        sharing.revoke(tenant, owner, thread);
        inaccessible(revoked);
        var deleted = publish(owner, null);
        service.permanentDeleteThread(tenant, owner, thread);
        inaccessible(deleted);
    }

    @Test
    void serializedSharedReactionsExposeOnlyEmoji() {
        var first = question();
        var reaction = reactions.addReaction(tenant, owner, first.getId(), "👍");
        assertThat(reaction.userId()).isEqualTo(owner);
        var key = publish(owner, null);
        TenantContext.clear();
        var page = shared.getSharedMessages(key, PageRequest.of(0, 10), request).getBody();
        var json = mapper.writeValueAsString(page);
        assertThat(json).doesNotContain(owner, reaction.id(), "userId", "ownerId");
        var item = mapper.readTree(json).path("content").get(0);
        assertThat((Object) item.path("reactions")).isEqualTo(mapper.readTree("[{\"emoji\":\"👍\"}]"));
        assertThat(item.path("feedback").isNull() || item.path("feedback").isMissingNode()).isTrue();
    }
    @Autowired ai.evacortex.nyravio.project.ProjectService projects;

    @Test
    void boundedPolicyRenewalAndRotationPreserveOnlyCurrentAccess() {
        sharing.configure(tenant, owner, true, 36, 0);
        String key = publish(owner, null);
        var old = sharing.state(tenant, owner, thread);
        assertThat(Duration.between(old.serverTime(), old.expiresAt()).toHours()).isBetween(35L, 36L);
        for (int invalid : new int[]{0, -1, 8761, Integer.MAX_VALUE}) {
            assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.RENEW,
                    invalid, old.publicationId(), 1L)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> sharing.configure(tenant, owner, true, invalid, 1))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(sharing.state(tenant, owner, thread).expiresAt()).isEqualTo(old.expiresAt());
        var next = sharing.change(tenant, owner, thread, SharingService.Action.RENEW, 2, old.publicationId(), 1L);
        assertThat(key.equals(next.shareId())).isTrue();
        assertThat(next.expiresAt()).isEqualTo(old.expiresAt().plus(Duration.ofHours(2)));
        var replacement = sharing.change(tenant, owner, thread, SharingService.Action.REISSUE, null, next.publicationId(), 1L);
        inaccessible(key);
        assertThat(replacement.publicationId()).isNotEqualTo(next.publicationId());
        assertThat(replacement.shareId().equals(sharing.state(tenant, owner, thread).shareId())).isTrue();
        var response = shared.view(replacement.shareId(), PageRequest.of(0, 10), request);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getHeaders().getFirst("Referrer-Policy")).isEqualTo("no-referrer");
        assertThat(jdbc.queryForObject("select count(*) from audit_log where tenant_id=? and action='THREAD_SHARE_READ'"
                + " and source_address=?", Integer.class, tenant, request.getRemoteAddr())).isOne();
        var stored = jdbc.queryForMap("select share_id,share_ciphertext from chat_threads where id=?", thread);
        assertThat(stored.toString().contains(replacement.shareId())).isFalse();
        sharing.configure(tenant, owner, false, 12, 1);
        inaccessible(replacement.shareId());
        assertThatThrownBy(() -> publish(owner, null)).isInstanceOf(ai.evacortex.nyravio.error.ForbiddenOperationException.class);
        for (var action : java.util.List.of(SharingService.Action.RENEW, SharingService.Action.REISSUE))
            assertThatThrownBy(() -> sharing.change(tenant, owner, thread, action, 2, replacement.publicationId(), null))
                    .isInstanceOf(ai.evacortex.nyravio.error.ForbiddenOperationException.class);
        sharing.revoke(tenant, owner, thread);
        sharing.configure(tenant, owner, true, 12, 2);
        inaccessible(replacement.shareId());
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.CREATE, 2, null, 1L))
                .isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
    }

    private boolean attempt(Runnable action, java.util.concurrent.CyclicBarrier start) throws Exception {
        TenantContext.set(tenant);
        try {
            start.await(10, java.util.concurrent.TimeUnit.SECONDS);
            action.run();
            return true;
        } catch (ai.evacortex.nyravio.error.ConflictException | ai.evacortex.nyravio.error.ForbiddenOperationException ex) {
            return false;
        } finally {
            TenantContext.clear();
        }
    }

    private int race(Runnable left, Runnable right) throws Exception {
        var start = new java.util.concurrent.CyclicBarrier(2);
        try (var executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            var a = executor.submit(() -> attempt(left, start));
            var b = executor.submit(() -> attempt(right, start));
            return (a.get(15, java.util.concurrent.TimeUnit.SECONDS) ? 1 : 0)
                    + (b.get(15, java.util.concurrent.TimeUnit.SECONDS) ? 1 : 0);
        }
    }

    @Test
    void concurrentCreateRotationRenewalRevocationAndDisableSerialize() throws Exception {
        Runnable create = () -> publish(owner, 1);
        assertThat(race(create, create)).isOne();
        for (var action : java.util.List.of(SharingService.Action.RENEW, SharingService.Action.REISSUE)) {
            var previous = sharing.state(tenant, owner, thread);
            race(() -> sharing.change(tenant, owner, thread, action, action == SharingService.Action.RENEW ? 1 : null, previous.publicationId(), null),
                    () -> sharing.revoke(tenant, owner, thread));
            inaccessible(previous.shareId());
            assertThat(sharing.state(tenant, owner, thread).status()).isEqualTo("none");
            create.run();
        }
        sharing.revoke(tenant, owner, thread);
        race(create, () -> sharing.configure(tenant, owner, false, 48, 0));
        sharing.configure(tenant, owner, true, 48, 1);
        assertThat(sharing.state(tenant, owner, thread).status()).isEqualTo("none");
    }

    @Test
    void expirationIsObservedOnceEvenAcrossConcurrentEndpoints() throws Exception {
        String key = publish(owner, 1);
        jdbc.update("update chat_threads set share_expires_at=current_timestamp where id=?", thread);
        race(() -> inaccessible(key), () -> inaccessible(key));
        assertThat(sharing.state(tenant, owner, thread).status()).isEqualTo("expired");
        assertThat(jdbc.queryForObject("select count(*) from audit_log where tenant_id=? and action='THREAD_SHARE_EXPIRED'",
                Integer.class, tenant)).isOne();
        publish(owner, 1);
        inaccessible(key);
    }

    @Test
    void losingAccountOrProjectAccessRequiresExplicitRepublication() {
        String key = publish(owner, null);
        User account = users.findById(owner).orElseThrow();
        account.setEnabled(false);
        users.save(account);
        inaccessible(key);
        account.setEnabled(true);
        users.save(account);
        inaccessible(key);
        String other = users.save(new User(tenant, "another@example.test", "Project owner", "unused", Role.USER)).getId();
        var project = projects.createProject(tenant, other, "Budget", null, null);
        projects.addMember(project.getId(), tenant, other, owner);
        thread = service.createThread(tenant, owner, "Report", project.getId(), null, null).getId();
        question();
        question();
        String scoped = publish(owner, 1);
        shared.getSharedThread(scoped, request);
        assertThat(shared.getSharedMessages(scoped, PageRequest.of(0, 1), request).getBody().hasNext()).isTrue();
        projects.removeMember(project.getId(), tenant, other, owner);
        assertThatThrownBy(() -> shared.getSharedMessages(scoped, PageRequest.of(1, 1), request))
                .isInstanceOf(ThreadNotFoundException.class);
        inaccessible(scoped);
        projects.addMember(project.getId(), tenant, other, owner);
        inaccessible(scoped);
    }

    @Test
    void failedRequiredAuditRollsBackTheCredential() {
        String key = publish(owner, 1);
        String id = sharing.state(tenant, owner, thread).publicationId();
        String constraint = "reject_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("alter table audit_log add constraint " + constraint
                + " check (action <> 'THREAD_SHARE_REISSUED' or tenant_id <> '" + tenant + "')");
        try {
            assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.REISSUE, null, id, null))
                    .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
            assertThat(key.equals(sharing.state(tenant, owner, thread).shareId())).isTrue();
        } finally {
            jdbc.execute("alter table audit_log drop constraint " + constraint);
        }
    }

    @Autowired ai.evacortex.nyravio.artifact.ArtifactRepository artifacts;

    @Test
    void publishedBranchAndCanvasRemainFrozenUntilExplicitUpdate() {
        var first = question();
        var answer = records.save(new ChatMessage(thread, tenant, MessageRole.ASSISTANT, "Original", "text"));
        var canvas = new ai.evacortex.nyravio.artifact.Artifact(thread, tenant, UUID.randomUUID().toString(),
                "formatted_document", owner);
        canvas.setContent("Initial plan");
        canvas.setMessageId(answer.getId());
        canvas.setVersion(1);
        artifacts.save(canvas);
        var link = create(tenant, owner, thread, 24, true);
        first.setTruncated(true);
        records.save(first);
        answer.setContent("Private edit");
        records.save(answer);
        records.save(new ChatMessage(thread, tenant, MessageRole.USER, "Later", "text"));
        var edit = new ai.evacortex.nyravio.artifact.Artifact(thread, tenant, canvas.getArtifactId(),
                "formatted_document", owner);
        edit.setMessageId(answer.getId());
        edit.setContent("Revised plan");
        edit.setVersion(2);
        artifacts.save(edit);
        for (var action : java.util.List.of(SharingService.Action.RENEW, SharingService.Action.REISSUE)) {
            link = sharing.change(tenant, owner, thread, action, action == SharingService.Action.RENEW ? 1 : null, link.publicationId(), null);
            var frozen = shared.view(link.shareId(), PageRequest.of(0, 50), request).getBody().content();
            assertThat(frozen).extracting(SharedMessageResponse::content).containsExactly("Question", "Original");
            assertThat(frozen.getLast().canvases().getFirst().content()).isEqualTo("Initial plan");
        }
        var review = sharing.review(tenant, owner, thread, link.publicationId(), 0, true);
        assertThat(review.changes()).extracting(PublicationSnapshots.Change::status).containsExactly("Changed","Added","Removed");
        var updated = sharing.change(tenant, owner, thread, SharingService.Action.UPDATE, null,
                link.publicationId(), 0L, true, review.confirmation());
        assertThat(updated.shareId().equals(link.shareId())).isTrue();
        assertThat(updated.expiresAt()).isEqualTo(link.expiresAt());
        var view = shared.view(link.shareId(), PageRequest.of(0, 50), request).getBody().content();
        assertThat(view).extracting(SharedMessageResponse::content).containsExactly("Private edit", "Later");
        assertThat(view.getFirst().canvases().getFirst().content()).isEqualTo("Revised plan");
        answer.setContent("x".repeat(2097153));
        records.save(answer);
        assertThatThrownBy(() -> sharing.review(tenant, owner, thread, updated.publicationId(), 0, true)).isInstanceOf(IllegalArgumentException.class);
        assertThat(shared.view(updated.shareId(), PageRequest.of(0, 50), request).getBody().content()).isEqualTo(view);
        sharing.revoke(tenant, owner, thread);
        assertThat(jdbc.queryForObject("select count(*) from chat_publications where thread_id=?", Integer.class, thread))
                .isZero();
    }
    @Test
    void cancelledStaleAndReplayedReviewsCannotPublishUnreviewedChanges() {
        var first = question();
        var key = publish(owner, 12);
        var active = sharing.state(tenant, owner, thread);
        String id = active.publicationId();
        first.setContent("Revised");
        records.save(first);
        var review = sharing.review(tenant, owner, thread, id, 0, false);
        assertThat(review.changes().getFirst().before().content()).isEqualTo("Question");
        assertThat(review.changes().getFirst().after().content()).isEqualTo("Revised");
        assertThat(shared.view(key, PageRequest.of(0, 1), request).getBody().content().getFirst().content())
                .isEqualTo("Question");
        question();
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.UPDATE,
                null, id, 0L, false, review.confirmation())).isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        var next = sharing.review(tenant, owner, thread, id, 0, false);
        request.addHeader("X-Snapshot-Revision", shared.getSharedThread(key, request).getBody().snapshotRevision());
        var result = sharing.change(tenant, owner, thread, SharingService.Action.UPDATE,
                null, id, 0L, false, next.confirmation());
        assertThat(result.expiresAt()).isEqualTo(active.expiresAt());
        assertThatThrownBy(() -> shared.view(key, PageRequest.of(1, 1), request))
                .isInstanceOf(ThreadNotFoundException.class);
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.UPDATE,
                null, id, 0L, false, next.confirmation())).isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.UPDATE,
                null, id, 0L, false)).isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
    }

    @Test
    void reissuePreservesTheExactDeadlineWithAnHourLeft() {
        var now = Instant.parse("2031-03-30T00:30:00Z");
        var oldClock = org.springframework.test.util.ReflectionTestUtils.getField(sharing, "clock");
        try {
            org.springframework.test.util.ReflectionTestUtils.setField(sharing, "clock",
                    java.time.Clock.fixed(now, java.time.ZoneOffset.UTC));
            var key = publish(owner, 1);
            var active = sharing.state(tenant, owner, thread);
            assertThatThrownBy(() -> sharing.change(tenant, owner, thread, SharingService.Action.REISSUE,
                    12, active.publicationId(), 0L)).isInstanceOf(IllegalArgumentException.class);
            var changed = sharing.change(tenant, owner, thread, SharingService.Action.REISSUE,
                    null, active.publicationId(), 0L);
            assertThat(changed.expiresAt()).isEqualTo(now.plusSeconds(3600));
            assertThat(changed.snapshot()).isEqualTo(active.snapshot());
            inaccessible(key);
            shared.getSharedThread(changed.shareId(), request);
            org.springframework.test.util.ReflectionTestUtils.setField(sharing, "clock",
                    java.time.Clock.fixed(changed.expiresAt(), java.time.ZoneOffset.UTC));
            inaccessible(changed.shareId());
        } finally {
            org.springframework.test.util.ReflectionTestUtils.setField(sharing, "clock", oldClock);
        }
    }

    @Autowired ai.evacortex.nyravio.audit.SharingAudit recovery;

    @Test
    void auditOutageDoesNotReverseWithdrawalAndRecoveryIsIdempotent() {
        String key = publish(owner, 1);
        String constraint = "reject_" + UUID.randomUUID().toString().replace("-", "");
        jdbc.execute("alter table audit_log add constraint " + constraint
                + " check (action <> 'THREAD_SHARE_REVOKED' or tenant_id <> '" + tenant + "')");
        try {
            sharing.revoke(tenant, owner, thread);
            inaccessible(key);
            assertThat(jdbc.queryForObject("select count(*) from sharing_audit_pending where tenant_id=?",
                    Integer.class, tenant)).isOne();
        } finally {
            jdbc.execute("alter table audit_log drop constraint " + constraint);
        }
        recovery.recover(tenant);
        recovery.recover(tenant);
        assertThat(jdbc.queryForObject("select count(*) from audit_log where tenant_id=? and action='THREAD_SHARE_REVOKED'",
                Integer.class, tenant)).isOne();
        inaccessible(key);
    }

    @Test
    void pendingGenerationBlocksCaptureAndMissingCanvasCannotResolveToANewerVersion() {
        var answer = new ChatMessage(thread, tenant, MessageRole.ASSISTANT, "Draft", "text");
        answer.setActiveGeneration(true);
        records.save(answer);
        assertThatThrownBy(() -> publish(owner, 1)).isInstanceOf(ai.evacortex.nyravio.error.ConflictException.class);
        answer.setActiveGeneration(false);
        records.save(answer);
        var artifact = new ai.evacortex.nyravio.artifact.Artifact(thread, tenant, UUID.randomUUID().toString(),
                "formatted_document", owner);
        artifact.setContent("First");
        artifact.setMessageId(answer.getId());
        artifact.setVersion(1);
        artifacts.save(artifact);
        var active = create(tenant, owner, thread, 1, true);
        var newer = new ai.evacortex.nyravio.artifact.Artifact(thread, tenant, artifact.getArtifactId(),
                "formatted_document", owner);
        newer.setMessageId(answer.getId());
        newer.setVersion(2);
        newer.setContent("Private");
        artifacts.save(newer);
        artifacts.delete(artifact);
        inaccessible(active.shareId());
    }
    @Test
    void tenantShutdownDoesNotBlockOrExtendIndependentPublications() {
        var primary = publish(owner, null);
        var other = "other-" + UUID.randomUUID();
        TenantContext.set(other);
        var member = createOwner(other);
        var chat = threads.save(new ChatThread(other, member, "Other", null, null, null));
        sharing.configure(other, member, true, 3, 0);
        var link = create(other, member, chat.getId(), null, false);
        assertThat(link.expiresAt()).isEqualTo(link.serverTime().plusSeconds(10800));
        TenantContext.set(tenant);
        sharing.configure(tenant, owner, false, 168, 0);
        sharing.configure(tenant, owner, true, 168, 1);
        inaccessible(primary);
        TenantContext.set(other);
        assertThat(shared.getSharedThread(link.shareId(), request).getBody().title()).isEqualTo("Other");
        sharing.revoke(other, member, chat.getId());
    }
}

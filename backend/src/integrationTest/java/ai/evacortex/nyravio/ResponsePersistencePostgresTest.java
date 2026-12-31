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

import ai.evacortex.nyravio.llm.ResponseProvenance;

import static org.assertj.core.api.Assertions.*;

import ai.evacortex.nyravio.agent.*;
import ai.evacortex.nyravio.chat.*;
import ai.evacortex.nyravio.identity.*;
import ai.evacortex.nyravio.llm.*;
import ai.evacortex.nyravio.tenant.*;
import ai.evacortex.nyravio.project.ProjectService;
import ai.evacortex.nyravio.project.ProjectRepository;
import ai.evacortex.nyravio.error.ForbiddenOperationException;
import ai.evacortex.nyravio.artifact.ArtifactService;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class ResponsePersistencePostgresTest extends PostgresIntegrationTestBase {
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired ThreadRepository threads;
    @Autowired MessageRepository messages;
    @Autowired MessageService messageService;
    @Autowired ChatTurnRequestRepository turns;
    @Autowired ManagedConversationHistoryService history;
    @Autowired InterruptedChatTurnRecovery recovery;
    @Autowired ChatCompletionHandler handler;
    @Autowired AgentTaskService tasks;
    @Autowired AgentTaskRepository taskRepository;
    @Autowired InstanceIdentity instance;
    @Autowired ArtifactService artifacts;
    @Autowired TransactionTemplate transaction;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    @AfterEach void clearTenant() { TenantContext.clear(); }

    private ChatThread fixture() {
        String tenant = "response-" + UUID.randomUUID().toString().substring(0, 8);
        ChatThread thread = transaction.execute(status -> {
            tenants.save(new Tenant(tenant, "Response test"));
            User user = users.save(new User(tenant, tenant + "@test.local", "User", "$2a$04$dummy", Role.USER));
            return threads.save(new ChatThread(tenant, user.getId(), "Response test", null, null, null));
        });
        TenantContext.set(tenant);
        return thread;
    }

    @Test
    void artifactEditPreservesHistoryAndRejectsCompetingRevision() {
        var thread = fixture();
        var base = artifacts.saveArtifact(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                null, "plot", "code", "Plot", "python", "first");
        var saved = artifacts.saveEdit(base, thread.getOwnerId(), "second");
        assertThat(saved.getVersion()).isEqualTo(2);
        assertThatThrownBy(() -> artifacts.saveEdit(base, thread.getOwnerId(), "stale"))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(artifacts.getArtifactVersion("plot", thread.getTenantId(), 1).getContent()).isEqualTo("first");
        assertThat(artifacts.getLatestArtifact("plot", thread.getTenantId()).getContent()).isEqualTo("second");
        assertThat(artifacts.getLatestArtifact("plot", "other")).isNull();
        assertThatThrownBy(() -> artifacts.saveArtifact("another", thread.getTenantId(), thread.getOwnerId(),
                null, "plot", "code", "Plot", "python", "other"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Autowired ThreadService threadService;
    @Autowired ai.evacortex.nyravio.search.HybridSearchService search;

    @Test
    void internalMessagesCannotSupplyConversationHitsOrPreviews() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        String user = thread.getOwnerId();
        String id = thread.getId();
        int dimensions = jdbc.queryForObject("SELECT atttypmod FROM pg_attribute "
                + "WHERE attrelid = 'chat_messages'::regclass AND attname = 'embedding'", Integer.class);
        String vector = "[1" + ",0".repeat(dimensions - 1) + "]";
        for (var role : java.util.List.of(MessageRole.SYSTEM, MessageRole.TOOL)) {
            String secret = role.name() + "Private841";
            var internal = new ChatMessage(id, tenant, role,
                    secret + " Shared741 Shared741 Shared741", "text/plain");
            internal.setEmbedding(vector);
            messages.save(internal);
            assertThat(messages.findSimilarMessageThreads(tenant, user, vector, null, 10)).isEmpty();
            assertThat(search.searchConversations(tenant, user, secret, null, 10)).isEmpty();
        }
        var visibleIds = new java.util.ArrayList<String>();
        for (var role : java.util.List.of(MessageRole.USER, MessageRole.ASSISTANT)) {
            String term = role.name() + "Visible841";
            var target = new ChatMessage(id, tenant, role, term + " Shared741", "text/plain");
            target.setEmbedding(vector);
            messages.save(target);
            visibleIds.add(target.getId());
            var semantic = messages.findSimilarMessageThreads(tenant, user, vector, null, 10);
            assertThat(semantic).hasSize(1);
            assertThat(semantic.getFirst()[5]).isIn(visibleIds);
            assertThat((String) semantic.getFirst()[6]).contains("Visible841").doesNotContain("Private841");
            var hits = search.searchConversations(tenant, user, term, null, 10);
            assertThat(hits).singleElement().extracting("messageId").isEqualTo(target.getId());
            assertThat(hits.getFirst().snippet()).contains(term).doesNotContain("Private841");
            var common = search.searchConversations(tenant, user, "Shared741", null, 10);
            assertThat(common).hasSize(1);
            assertThat(common.getFirst().snippet()).contains("Visible841").doesNotContain("Private841");
            assertThat(common.getFirst().messageId()).isIn(visibleIds);
        }
        var title = search.searchConversations(tenant, user, "Response", null, 10);
        assertThat(title).singleElement().extracting("messageId").isNull();
        assertThat(title.getFirst().snippet()).doesNotContain("Private841");
    }

    @Test
    void conversationHitIdentifiesTheVisibleMessageBeyondTheSnippetPrefix() {
        var parent = fixture();
        String tenant = parent.getTenantId();
        String user = parent.getOwnerId();
        var project = projects.createProject(tenant, user, "Bay", null, null);
        var thread = threadService.createThread(tenant, user, "Arctic", project.getId(), null, null);
        String id = thread.getId();
        for (int i = 0; i < 24; i++) {
            messages.save(new ChatMessage(id, tenant, MessageRole.USER, "Coast " + i, "text/plain"));
        }
        var target = messages.save(new ChatMessage(id, tenant, MessageRole.USER,
                "coast ".repeat(100) + "Маяк742 Harbor556", "text/plain"));
        var alternate = new ChatMessage(id, tenant, MessageRole.USER, "Hidden997", "text/plain");
        alternate.setTruncated(true);
        messages.save(alternate);
        for (String term : java.util.List.of("Маяк742", "Harbor556")) {
            var hits = search.searchConversations(tenant, user, term, project.getId(), 10);
            assertThat(hits).hasSize(1);
            assertThat(hits.getFirst().snippet()).contains(term);
            assertThat(hits.getFirst()).extracting("messageId").isEqualTo(target.getId());
        }
        assertThat(search.searchConversations(tenant, user, "Arctic", null, 10))
                .singleElement().extracting("messageId").isNull();
        assertThat(search.searchConversations(tenant, user, "Hidden997", null, 10)).isEmpty();
        assertThat(search.searchConversations(tenant, user, "Harbor556", "other", 10)).isEmpty();
        assertThat(search.searchConversations(tenant, "other", "Harbor556", null, 10)).isEmpty();
        assertThat(search.searchConversations("other", user, "Harbor556", null, 10)).isEmpty();
    }

    @Test
    void anchoredPageUsesTheActiveBranchAndBatchesSiblingIds() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        String user = thread.getOwnerId();
        String id = thread.getId();
        var first = messages.save(new ChatMessage(id, tenant, MessageRole.USER, "Harbor556", "text/plain"));
        var hidden = new ChatMessage(id, tenant, MessageRole.USER, "Harbor556", "text/plain");
        hidden.setTruncated(true);
        messages.save(hidden);
        String previous = first.getId();
        for (int i = 0; i < 8; i++) {
            var next = new ChatMessage(id, tenant, MessageRole.USER, "Harbor556", "text/plain");
            next.setParentMessageId(previous);
            previous = messages.save(next).getId();
        }
        var request = org.springframework.data.domain.PageRequest.of(0, 3);
        var page = messageService.pageContaining(id, tenant, user, first.getId(), request);
        assertThat(page.getNumber()).isEqualTo(2);
        assertThat(page.getContent()).hasSize(3).extracting(ChatMessage::getId).contains(first.getId());
        assertThat(messages.siblingIds(id, tenant, java.util.List.of(first.getId(), previous)))
                .extracting(row -> row[1]).containsExactlyInAnyOrder(first.getId(), hidden.getId(), previous);
        assertThat(messages.siblingIds(id, "other", java.util.List.of(first.getId()))).isEmpty();
        assertThatThrownBy(() -> messageService.pageContaining(id, tenant, user, hidden.getId(), request))
                .isInstanceOf(MessageNotFoundException.class);
        assertThatThrownBy(() -> messageService.pageContaining(id, tenant, "other", first.getId(), request))
                .isInstanceOf(ThreadNotFoundException.class);
        assertThatThrownBy(() -> messageService.pageContaining(id, "other", user, first.getId(), request))
                .isInstanceOf(ThreadNotFoundException.class);
        var hits = search.searchConversations(tenant, user, "Harbor556", null, 10);
        assertThat(hits).singleElement().extracting("messageId").isEqualTo(first.getId());
    }

    @Test
    void onlyCommittedThreadsPublishCreationToTheTenantAuditQueue() {
        var existing = fixture();
        String tenant = existing.getTenantId();
        String user = existing.getOwnerId();
        String rolledBack = UUID.randomUUID().toString();
        assertThatThrownBy(() -> history.prepareFirstTurn(rolledBack, tenant, user, null, "first",
                "invalid", java.util.List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(threads.findById(rolledBack)).isEmpty();
        String denied = UUID.randomUUID().toString();
        assertThatThrownBy(() -> history.prepareFirstTurn(denied, tenant, user, UUID.randomUUID().toString(),
                "first", UUID.randomUUID().toString(), java.util.List.of()))
                .isInstanceOf(ai.evacortex.nyravio.error.ForbiddenOperationException.class);

        String committed = UUID.randomUUID().toString();
        history.prepareFirstTurn(committed, tenant, user, null, "first",
                UUID.randomUUID().toString(), java.util.List.of());
        assertThatThrownBy(() -> history.prepareFirstTurn(committed, tenant, user, null, "duplicate",
                UUID.randomUUID().toString(), java.util.List.of())).isInstanceOf(RuntimeException.class);

        // The independent audit worker drains in FIFO order. Wait for a later,
        // ordinary creation before asserting that no earlier event escaped.
        String marker = threadService.createThread(tenant, user, "Marker", null, null, null).getId();
        String sql = "select resource_id from audit_log where resource_type='THREAD' and action='CREATED' ";
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(jdbc.queryForList(sql + "and tenant_id=? and actor_id=? and resource_id=?",
                        String.class, tenant, user, marker)).containsExactly(marker));
        assertThat(jdbc.queryForList(sql + "and tenant_id=? and actor_id=?", String.class, tenant, user))
                .containsExactlyInAnyOrder(committed, marker);
        assertThat(jdbc.queryForList(sql + "and resource_id in (?,?,?,?)", String.class,
                committed, marker, denied, rolledBack)).containsExactlyInAnyOrder(committed, marker);
    }

    @Autowired ProjectService projects;
    @Autowired ProjectRepository projectRepository;

    @Test
    void archivalRejectsCreationAndOutstandingFirstTurnsWithoutPublishingAuditEvents() {
        var existing = fixture();
        String tenant = existing.getTenantId();
        String user = existing.getOwnerId();
        String project = projects.createProject(tenant, user, "Bay", null, null).getId();
        String draft = threadService.draftThread(tenant, user, project).getId();
        var archived = projects.archiveProject(project, tenant, user);
        assertThat(projects.getProject(project, tenant, user, Role.USER).isArchived()).isTrue();
        assertThatThrownBy(() -> threadService.createThread(tenant, user, "New", project, null, null))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> threadService.draftThread(tenant, user, project))
                .isInstanceOf(ForbiddenOperationException.class);
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThatThrownBy(() -> history.prepareFirstTurn(draft, tenant, user, project,
                    "first", UUID.randomUUID().toString(), java.util.List.of()))
                    .isInstanceOf(ForbiddenOperationException.class);
        }
        assertThat(threads.findById(draft)).isEmpty();
        assertThat(jdbc.queryForObject("select count(*) from chat_messages where thread_id=?",
                Long.class, draft)).isZero();

        archived.setArchived(false);
        projectRepository.save(archived);
        assertThatThrownBy(() -> threadService.draftThread("other", user, project))
                .isInstanceOf(ForbiddenOperationException.class);
        assertThatThrownBy(() -> threadService.draftThread(tenant, "stranger", project))
                .isInstanceOf(ForbiddenOperationException.class);
        history.prepareFirstTurn(draft, tenant, user, project, "first",
                UUID.randomUUID().toString(), java.util.List.of());
        assertThat(threads.findById(draft).orElseThrow().getProjectId()).isEqualTo(project);
        String marker = threadService.createThread(tenant, user, "Marker", project, null, null).getId();
        String sql = "select resource_id from audit_log where resource_type='THREAD' and action='CREATED' "
                + "and tenant_id=? and actor_id=?";
        org.awaitility.Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() ->
                assertThat(jdbc.queryForList(sql, String.class, tenant, user))
                        .containsExactlyInAnyOrder(draft, marker));
    }

    @Test void abandonedDraftIsTransientAndFirstTurnIsInsertOnly() {
        ChatThread existing = fixture();
        String tenant = existing.getTenantId();
        String user = existing.getOwnerId();
        String id = threadService.draftThread(tenant, user, null).getId();
        assertThat(threads.findById(id)).isEmpty();
        assertThatThrownBy(() -> history.prepareFirstTurn(id, tenant, user, null, "first",
                "invalid", java.util.List.of())).isInstanceOf(IllegalArgumentException.class);
        assertThat(threads.findById(id)).isEmpty();
        var first = history.prepareFirstTurn(id, tenant, user, null, "first",
                UUID.randomUUID().toString(), java.util.List.of());
        assertThat(messages.findById(first.userMessageId())).isPresent();
        for (String owner : java.util.List.of(user, "another-user")) {
            assertThatThrownBy(() -> history.prepareFirstTurn(id, tenant, owner, null, "other",
                    UUID.randomUUID().toString(), java.util.List.of())).isInstanceOf(RuntimeException.class);
        }
        assertThat(threads.findById(id).orElseThrow().getOwnerId()).isEqualTo(user);
        assertThat(messages.findById(first.userMessageId()).orElseThrow().getContent()).isEqualTo("first");
        assertThat(threads.findById(existing.getId())).isPresent();
    }

    @Test void keepsOnlyAnAuthenticatedDeliveredPrefixOnceAfterCancellation() {
        var thread = fixture();
        String tenant = thread.getTenantId(), owner = thread.getOwnerId(), chat = thread.getId();
        String id = UUID.randomUUID().toString();
        var prepared = history.prepareTurn(chat, tenant, owner, "Question", id, null, null,
                thread.getActiveHeadMessageId());
        String text = "Visible result ✓";
        prepared.receipt().append("Visible ");
        String receipt = prepared.receipt().append("result ✓");
        prepared.receipt().append("late output");
        assertThat(history.keepPartial(id, chat, tenant, owner, text, receipt)).isFalse();
        var summary = new ResponseProvenance.Summary(java.util.List.of(), java.util.List.of(),
                java.util.List.of(new ResponseProvenance.Activity("read_skill", "completed", 1, 27L, 0)), false);
        history.checkpointProvenance(id, tenant, owner, prepared.receipt().checkpoint(new ResponseProvenance.Snapshot(summary,
                new ResponseProvenance.References(null, java.util.List.of(), java.util.List.of()))));
        assertThat(history.cancelTurn(id, tenant, owner)).isTrue();
        assertThat(history.keepPartial(id, chat, tenant, "other", text, receipt)).isFalse();
        assertThat(history.keepPartial(id, chat, tenant, owner, text + " altered", receipt)).isFalse();
        assertThat(history.keepPartial(id, chat, tenant, owner, text, receipt)).isTrue();
        String head = threads.findById(chat).orElseThrow().getActiveHeadMessageId();
        assertThat(history.keepPartial(id, chat, tenant, owner, text, receipt)).isTrue();
        assertThat(threads.findById(chat).orElseThrow().getActiveHeadMessageId()).isEqualTo(head);
        var answer = messages.findById(head).orElseThrow();
        assertThat(answer.getFinishReason()).isEqualTo("partial");
        assertThat(answer.getMetadata()).contains("read_skill", "durationMs", "27");
        assertThat(answer.getContent()).isEqualTo(text);
        assertThat(answer.getParentMessageId()).isEqualTo(prepared.userMessageId());
        assertThat(answer.getToolCalls()).isNull();
    }

    @Test
    void earlyReceiptKeepsOnlyApplicableEvidenceAndSeparatesSubsequentActions() {
        var thread = fixture();
        String tenant = thread.getTenantId(), owner = thread.getOwnerId(), chat = thread.getId();
        String id = UUID.randomUUID().toString();
        var prefix = history.prepareTurn(chat, tenant, owner, "Question", id, null, null,
                thread.getActiveHeadMessageId()).receipt();
        var first = new ResponseProvenance.Round(1, java.util.List.of(), 1, 0, 0, 1);
        var x = new ResponseProvenance.Document("first", "v", 5, java.util.List.of(1), true);
        var early = new ResponseProvenance.Snapshot(
                new ResponseProvenance.Summary(java.util.List.of(), java.util.List.of(first), java.util.List.of(), false),
                new ResponseProvenance.References(null, java.util.List.of(x), java.util.List.of()));
        history.checkpointProvenance(id, tenant, owner, prefix.checkpoint(early));
        String text = "Бюджет 🌍\n[Document source](/verified)";
        var receipt = prefix.append(text);
        var second = new ResponseProvenance.Round(2, java.util.List.of(1), 3, 1, 1, 3);
        var late = new ResponseProvenance.Snapshot(
                new ResponseProvenance.Summary(java.util.List.of(new ResponseProvenance.Web(1, "https://late.example", "Late", "")),
                        java.util.List.of(first, second), java.util.List.of(
                                new ResponseProvenance.Activity("remember", "completed", 1, 17L, 0)), false),
                new ResponseProvenance.References(null, java.util.List.of(
                        new ResponseProvenance.Document("first", "v", 5, java.util.List.of(1, 2), true),
                        new ResponseProvenance.Document("extension", "v", 10, java.util.List.of(2), false),
                        new ResponseProvenance.Document("second", "v", 9, java.util.List.of(2), true)),
                        java.util.List.of(new ResponseProvenance.Conversation("neighbor", 1, java.util.List.of(2))),
                        java.util.List.of(new ResponseProvenance.Document("derived", "v", 9, java.util.List.of(), false))));
        history.checkpointProvenance(id, tenant, owner, prefix.checkpoint(late));
        var later = prefix.append(" More [Document source](/second)");
        assertThat(history.cancelTurn(id, tenant, owner)).isTrue();
        assertThat(history.keepPartial(id, chat, tenant, owner, text, receipt)).isTrue();
        assertThat(history.keepPartial(id, chat, tenant, owner, text, receipt)).isTrue();
        assertThat(history.keepPartial(id, chat, tenant, owner, text + " More [Document source](/second)", later)).isFalse();
        var saved = messages.findById(turns.findById(id).orElseThrow().keptMessageId()).orElseThrow();
        assertThat(saved.getContent()).isEqualTo(text);
        assertThat(saved.getMetadata()).doesNotContain("second", "extension", "derived", "neighbor", "late.example", "\"number\":2")
                .contains("\"cited\":true", "\"rounds\":[1]", "remember", "\"position\":\"AFTER\"");
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void cancellationWithStaleEntitySealsEvidenceBeforeImmediateKeep(boolean includeLink) throws Exception {
        var thread = fixture();
        String tenant = thread.getTenantId(), owner = thread.getOwnerId(), chat = thread.getId();
        String id = UUID.randomUUID().toString();
        var prefix = history.prepareTurn(chat, tenant, owner, "Question", id, null, null,
                thread.getActiveHeadMessageId()).receipt();
        String first = "Budget ✓ ", link = "[Document source](/verified)";
        var early = prefix.append(first);
        var proof = new ResponseProvenance.Snapshot(
                new ResponseProvenance.Summary(java.util.List.of(), java.util.List.of(), java.util.List.of(), false),
                new ResponseProvenance.References(null, java.util.List.of(
                        new ResponseProvenance.Document("chunk", "v", 5, java.util.List.of(1), true)), java.util.List.of()));
        String metadata = prefix.checkpoint(proof);
        String receipt = includeLink ? prefix.append(link) : early;
        String text = includeLink ? first + link : first;

        var loaded = new CountDownLatch(1);
        var committed = new CountDownLatch(1);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var cancellation = executor.submit(() -> {
                TenantContext.set(tenant);
                try {
                    transaction.executeWithoutResult(tx -> {
                        assertThat(turns.findById(id).orElseThrow().partialProvenance()).isNull();
                        loaded.countDown();
                        try {
                            assertThat(committed.await(15, TimeUnit.SECONDS)).isTrue();
                        } catch (InterruptedException ex) {
                            throw new IllegalStateException(ex);
                        }
                        assertThat(turns.lockPartialCheckpoint(id, tenant, "other")).isNull();
                        assertThat(turns.lockPartialCheckpoint(id, tenant, owner)).isEqualTo(metadata);
                        if (includeLink) assertThat(history.cancelTurn(id, tenant, owner)).isTrue();
                        else history.finishTurn(id, tenant, owner, false);
                    });
                    return history.keepPartial(id, chat, tenant, owner, text, receipt);
                } finally {
                    TenantContext.clear();
                }
            });
            try {
                assertThat(loaded.await(15, TimeUnit.SECONDS)).isTrue();
                history.checkpointProvenance(id, tenant, owner, metadata);
                transaction.executeWithoutResult(tx -> {
                    history.finishTurn(id, tenant, owner, false);
                    turns.flush();
                    tx.setRollbackOnly();
                });
                assertThat(history.keepPartial(id, chat, tenant, owner, text, receipt)).isFalse();
            } finally {
                committed.countDown();
            }
            assertThat(cancellation.get(15, TimeUnit.SECONDS)).isTrue();
        }
        assertThat(history.cancelTurn(id, tenant, owner)).isTrue();
        assertThat(history.keepPartial(id, chat, tenant, owner, text, receipt)).isTrue();
        var turn = turns.findById(id).orElseThrow();
        assertThat(turn.partialProvenance()).isNull();
        var saved = messages.findById(turn.keptMessageId()).orElseThrow();
        assertThat(saved.getMetadata()).contains("\"cited\":" + includeLink).doesNotContain("citationStarts");
        assertThat(saved.getContent()).isEqualTo(text);
    }

    @Test void anotherAdmissionInvalidatesAnEarlierDraft() {
        var thread = fixture();
        String tenant = thread.getTenantId(), owner = thread.getOwnerId(), chat = thread.getId();
        String id = UUID.randomUUID().toString();
        var first = history.prepareTurn(chat, tenant, owner, "Question", id, null, null, thread.getActiveHeadMessageId());
        String receipt = first.receipt().append("draft");
        history.finishTurn(id, tenant, owner, false);
        history.prepareTurn(chat, tenant, owner, "Next", UUID.randomUUID().toString(), null, null, first.userMessageId());
        assertThat(history.keepPartial(id, chat, tenant, owner, "draft", receipt)).isFalse();
    }

    private ChatCompletionRequest prepare(ChatThread thread, String id) {
        var prepared = history.prepareTurn(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                "Question", id, null, null, thread.getActiveHeadMessageId());
        return new ChatCompletionRequest("registered-model", prepared.messages(), true,
                null, null, null, null, null, null, null,
                Map.of("chat_id", thread.getId(), "nyravio.request_id", id,
                        "nyravio.prepared_user_persisted", "true",
                        "nyravio.prepared_user_message_id", prepared.userMessageId()));
    }

    @Test void agentUsageRetainsIndependentCoverageAcrossCalls() {
        ChatThread thread = fixture();
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), null,
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.addTokenUsage(task, 0, null);
        var initial = AgentTaskResponse.from(taskRepository.findById(task.getId()).orElseThrow());
        assertThat(initial.inputUsage().name()).isEqualTo("COMPLETE");
        assertThat(initial.outputUsage().name()).isEqualTo("UNAVAILABLE");
        tasks.addTokenUsage(task, 5000, 300);
        tasks.addTokenUsage(task, null, 800);
        tasks.addTokenUsage(task, 8000, 1000);
        var summary = AgentTaskResponse.from(taskRepository.findById(task.getId()).orElseThrow());
        assertThat(summary.totalInputTokens()).isEqualTo(13000);
        assertThat(summary.totalOutputTokens()).isEqualTo(2100);
        assertThat(summary.inputUsage().name()).isEqualTo("PARTIAL");
        assertThat(summary.outputUsage().name()).isEqualTo("PARTIAL");
    }

    @Test void intermediateWritesRollbackTogetherAndCannotFollowCancellationOrReclaim() {
        ChatThread thread = fixture();
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), null,
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.startTask(task, instance.getInstanceId(), Instant.now().plusSeconds(120));
        assertThatThrownBy(() -> tasks.persistMessages(task, null, null, () -> {
            messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                    MessageRole.ASSISTANT, "tool call", null, null, null, null, null, null, null, null);
            messages.flush();
            throw new IllegalStateException("tool result persistence failed");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isNull();
        transaction.executeWithoutResult(status -> {
            var current = taskRepository.findById(task.getId()).orElseThrow();
            current.setOwnerInstanceId("another-instance");
            taskRepository.save(current);
        });
        assertThatThrownBy(() -> tasks.persistMessages(task, null, null, () -> fail("late write")))
                .isInstanceOf(CancellationException.class);
        assertThat(tasks.completeTaskById(task.getId())).isFalse();
        assertThat(tasks.failTaskById(task.getId(), "late failure")).isFalse();
        assertThat(tasks.tryCancelTask(task.getId(), task.getTenantId(), task.getOwnerId(), "Stop")).isTrue();
        assertThatThrownBy(() -> tasks.persistMessages(task, null, null, () -> fail("late write")))
                .isInstanceOf(CancellationException.class);
    }

    @Test void completedTaskDoesNotProduceCancellationAndLateBranchWritesAreRejected() {
        ChatThread thread = fixture();
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), null,
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.startTask(task, instance.getInstanceId(), Instant.now().plusSeconds(120));
        StepVerifier.create(tasks.cancellationSignal(task, Duration.ofMillis(10)))
                .then(() -> assertThat(tasks.completeTaskById(task.getId())).isTrue())
                .expectNoEvent(Duration.ofMillis(100)).thenCancel().verify();
        assertThat(taskRepository.findById(task.getId()).orElseThrow().getState()).isEqualTo(TaskState.COMPLETED);
        assertThatThrownBy(() -> tasks.persistMessages(task, null, null, () -> fail("late write")))
                .isInstanceOf(CancellationException.class);
    }
    @Test void managedCompletionAndFailureHaveAuthoritativeTerminalOutcomes() {
        ChatThread thread = fixture();
        String id = UUID.randomUUID().toString();
        turns.save(new ChatTurnRequest(id, thread.getId(), thread.getTenantId(), thread.getOwnerId()));
        StepVerifier.create(history.cancellationSignal(id, thread.getTenantId(), thread.getOwnerId(), Duration.ofMillis(10)))
                .then(() -> history.completeTurnOrThrow(id, thread.getTenantId(), thread.getOwnerId()))
                .expectNoEvent(Duration.ofMillis(100)).thenCancel().verify();
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("COMPLETED");
    }
    @Test void incompleteRoundKeepsKnownTotalsButNoExactOutput() {
        ChatThread thread = fixture();
        var request = prepare(thread, UUID.randomUUID().toString());
        var last = new StreamEvent.UsageReport(30, null, null, null, null, 1);
        StepVerifier.create(handler.wrapWithPersistence(Flux.just(
                new StreamEvent.UsageReport(100, 40, 10, 20, null, 0), last, last,
                new StreamEvent.ContentDelta("Answer"), new StreamEvent.FinishEvent(FinishReason.STOP, null)),
                request, thread.getTenantId(), thread.getOwnerId())).expectNextCount(5).verifyComplete();
        String head = threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId();
        ChatMessage answer = messages.findById(head).orElseThrow();
        assertThat(answer.getTokenCount()).isNull();
        var usage = new tools.jackson.databind.ObjectMapper().readTree(answer.getMetadata()).get("usage");
        assertThat(usage.get("last").get("promptTokens").asInt()).isEqualTo(30);
        assertThat(usage.get("totals").get("promptTokens").asInt()).isEqualTo(130);
        assertThat(usage.get("totals").get("completionTokens").asInt()).isEqualTo(40);
        assertThat(usage.get("missing").toString()).contains("OUTPUT");
    }

    @Test void managedAssistantAndNullEmbeddingCommitTogether() {
        ChatThread thread = fixture();
        String id = UUID.randomUUID().toString();
        var request = prepare(thread, id);
        StepVerifier.create(handler.wrapWithPersistence(Flux.just(
                new StreamEvent.ContentDelta("Answer"), new StreamEvent.FinishEvent(FinishReason.STOP, null)),
                request, thread.getTenantId(), thread.getOwnerId())).expectNextCount(2).verifyComplete();
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("COMPLETED");
        String head = threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId();
        ChatMessage answer = messages.findById(head).orElseThrow();
        assertThat(answer.getContent()).isEqualTo("Answer");
        assertThat(answer.getEmbedding()).isNull();
    }

    @Test void interruptedManagedTurnRestoresHeadAndAllowsNextRequest() {
        ChatThread thread = fixture();
        String interruptedId = UUID.randomUUID().toString();
        ChatCompletionRequest interrupted = prepare(thread, interruptedId);
        String interruptedUser = interrupted.auxiliaryFields().get("nyravio.prepared_user_message_id");
        assertThat(turns.findById(interruptedId).orElseThrow().getStatus()).isEqualTo("IN_PROGRESS");

        TenantContext.clear();
        recovery.recover();
        assertThat(TenantContext.get()).isNull();
        TenantContext.set(thread.getTenantId());
        assertThat(turns.findById(interruptedId).orElseThrow().getStatus()).isEqualTo("FAILED");
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId())
                .isEqualTo(interruptedUser);
        assertThat(messages.findById(interruptedUser).orElseThrow().isTruncated()).isFalse();

        String nextId = UUID.randomUUID().toString();
        ChatCompletionRequest next = prepare(threads.findById(thread.getId()).orElseThrow(), nextId);
        String nextUser = next.auxiliaryFields().get("nyravio.prepared_user_message_id");
        assertThat(messages.findById(nextUser).orElseThrow().getParentMessageId()).isEqualTo(interruptedUser);
        StepVerifier.create(handler.wrapWithPersistence(Flux.just(
                new StreamEvent.ContentDelta("Recovered answer"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null)),
                next, thread.getTenantId(), thread.getOwnerId())).expectNextCount(2).verifyComplete();
        assertThat(turns.findById(nextId).orElseThrow().getStatus()).isEqualTo("COMPLETED");
        ChatMessage answer = messages.findById(threads.findById(thread.getId()).orElseThrow()
                .getActiveHeadMessageId()).orElseThrow();
        assertThat(answer.getParentMessageId()).isEqualTo(nextUser);
        assertThat(answer.getContent()).isEqualTo("Recovered answer");
    }

    @Test void vectorUpdateSearchAndEditUseNativePostgresType() {
        ChatThread thread = fixture();
        ChatMessage user = messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                MessageRole.USER, "Long searchable technical document about the vector index and PostgreSQL compatibility", null,
                null, null, null, null, null, null, null);
        int dimensions = jdbc.queryForObject("SELECT atttypmod FROM pg_attribute WHERE attrelid = 'chat_messages'::regclass AND attname = 'embedding'", Integer.class);
        String vector = "[" + "1," + "0,".repeat(dimensions - 2) + "0]";
        assertThat(messages.updateEmbeddingIfCurrent(user.getId(), thread.getTenantId(), vector, user.getEditCount())).isEqualTo(1);
        assertThat(messages.findById(user.getId()).orElseThrow().getEmbedding()).isEqualTo(vector);
        assertThat(messages.findSimilarMessageThreads(thread.getTenantId(), thread.getOwnerId(), vector, null, 5)).isNotEmpty();
        messageService.editMessage(thread.getTenantId(), thread.getOwnerId(), thread.getId(), user.getId(), "Edited searchable content");
        assertThat(messages.findById(user.getId()).orElseThrow().getEmbedding()).isNull();
    }

    @Test void failedOrdinaryTurnKeepsUserAndHidesCommittedAgentHistory() {
        ChatThread thread = fixture();
        String id = UUID.randomUUID().toString();
        var request = prepare(thread, id);
        String userId = request.auxiliaryFields().get("nyravio.prepared_user_message_id");
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), userId,
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.startTask(task, instance.getInstanceId(), Instant.now().plusSeconds(120));
        final String[] intermediate = new String[1];
        tasks.persistMessages(task, id, userId, () -> intermediate[0] = messageService.createMessage(
                thread.getId(), thread.getTenantId(), thread.getOwnerId(), MessageRole.ASSISTANT,
                "intermediate", null, null, null, userId, null, null, null, null).getId());
        history.finishTurn(id, thread.getTenantId(), thread.getOwnerId(), false);
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("FAILED");
        assertThat(messages.findById(userId).orElseThrow().isTruncated()).isFalse();
        assertThat(messages.findById(intermediate[0]).orElseThrow().isTruncated()).isTrue();
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isEqualTo(userId);
        assertThatThrownBy(() -> tasks.persistMessages(task, id, intermediate[0], () -> fail("late write")))
                .isInstanceOf(CancellationException.class);
    }

    @Test void agentToolHistoryAndFinalAnswerCommitInManagedTurn() {
        ChatThread thread = fixture();
        String id = UUID.randomUUID().toString();
        var request = prepare(thread, id);
        String userId = request.auxiliaryFields().get("nyravio.prepared_user_message_id");
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), userId,
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.startTask(task, instance.getInstanceId(), Instant.now().plusSeconds(120));
        final String[] parent = new String[1];
        tasks.persistMessages(task, id, userId, () -> {
            String call = messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                    MessageRole.ASSISTANT, null, null, "[{\"id\":\"call-1\",\"type\":\"function\",\"function\":{\"name\":\"search\",\"arguments\":\"{}\"}}]",
                    null, userId, null, "registered-model", "tool_call", null).getId();
            parent[0] = messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                    MessageRole.TOOL, "result", null, null, "call-1", call, null, null, null, null).getId();
        });
        StepVerifier.create(handler.wrapWithPersistence(Flux.just(new StreamEvent.TaskStarted(task.getId(), "running", "inline"),
                new StreamEvent.AgentParentResolved(parent[0]), new StreamEvent.ContentDelta("Final"),
                new StreamEvent.FinishEvent(FinishReason.STOP, null)), request,
                thread.getTenantId(), thread.getOwnerId())).expectNextCount(4).verifyComplete();
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("COMPLETED");
        assertThat(taskRepository.findById(task.getId()).orElseThrow().getState()).isEqualTo(TaskState.COMPLETED);
        ChatMessage finalMessage = messages.findById(threads.findById(thread.getId()).orElseThrow()
                .getActiveHeadMessageId()).orElseThrow();
        assertThat(finalMessage.getContent()).isEqualTo("Final");
        assertThat(finalMessage.getParentMessageId()).isEqualTo(parent[0]);
    }

    @Test void regenerationRestoresOriginalAnswerAfterCommittedIntermediateFlush() {
        ChatThread thread = fixture();
        ChatMessage user = messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                MessageRole.USER, "Question", null, null, null, null, null, null, null, null);
        ChatMessage original = messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                MessageRole.ASSISTANT, "Original", null, null, null, user.getId(), null, null, null, null);
        String id = UUID.randomUUID().toString();
        history.prepareTurn(thread.getId(), thread.getTenantId(), thread.getOwnerId(), null,
                id, "regenerate", original.getId(), original.getId());
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), user.getId(),
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.startTask(task, instance.getInstanceId(), Instant.now().plusSeconds(120));
        final String[] flushed = new String[1];
        tasks.persistMessages(task, id, user.getId(), () -> flushed[0] = messageService.createMessage(
                thread.getId(), thread.getTenantId(), thread.getOwnerId(), MessageRole.ASSISTANT,
                "partial", null, null, null, user.getId(), null, null, null, null).getId());
        assertThat(history.cancelTurn(id, thread.getTenantId(), thread.getOwnerId())).isTrue();
        assertThat(messages.findById(original.getId()).orElseThrow().isTruncated()).isFalse();
        assertThat(messages.findById(flushed[0]).orElseThrow().isTruncated()).isTrue();
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isEqualTo(original.getId());
        assertThatThrownBy(() -> tasks.persistMessages(task, id, flushed[0], () -> fail("late write")))
                .isInstanceOf(CancellationException.class);
    }

    @Test void failedRetryRestoresExistingUserAfterCommittedIntermediateHistory() {
        ChatThread thread = fixture();
        ChatMessage user = messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                MessageRole.USER, "Retry this question", null, null, null, null, null, null, null, null);
        String requestId = UUID.randomUUID().toString();
        history.prepareTurn(thread.getId(), thread.getTenantId(), thread.getOwnerId(), null,
                requestId, "regenerate", user.getId(), user.getId());
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), user.getId(),
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.startTask(task, instance.getInstanceId(), Instant.now().plusSeconds(120));
        final String[] intermediate = new String[1];
        tasks.persistMessages(task, requestId, user.getId(), () -> {
            intermediate[0] = messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                    MessageRole.ASSISTANT, "intermediate", null, null, null, user.getId(), null, null, null, null).getId();
            messages.flush();
        });
        history.finishTurn(requestId, thread.getTenantId(), thread.getOwnerId(), false);
        assertThat(turns.findById(requestId).orElseThrow().getStatus()).isEqualTo("FAILED");
        assertThat(messages.findById(user.getId()).orElseThrow().isTruncated()).isFalse();
        assertThat(messages.findById(intermediate[0]).orElseThrow().isTruncated()).isTrue();
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isEqualTo(user.getId());
    }

    @Test
    void wrongPrincipalAndMissingOperationsCannotFinalizeOrCancelAnActiveRequest() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        String owner = thread.getOwnerId();
        String id = UUID.randomUUID().toString();
        prepare(thread, id);
        String head = threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId();
        history.finishTurn(null, tenant, owner, false);
        assertThatIllegalStateException().isThrownBy(() -> history.completeTurnOrThrow(null, tenant, owner));
        String missing = UUID.randomUUID().toString();
        history.finishTurn(missing, tenant, owner, true);
        assertThatIllegalStateException().isThrownBy(() -> history.completeTurnOrThrow(missing, tenant, owner));
        for (boolean wrongTenant : new boolean[]{true, false}) {
            String scope = wrongTenant ? "other" : tenant;
            String actor = wrongTenant ? owner : "other";
            assertThat(history.cancelTurn(id, scope, actor)).isFalse();
            history.finishTurn(id, scope, actor, false);
            assertThatIllegalStateException().isThrownBy(() -> history.completeTurnOrThrow(id, scope, actor))
                    .withMessageContaining("not owned");
        }
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("IN_PROGRESS");
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isEqualTo(head);
        history.finishTurn(id, tenant, owner, true);
        history.finishTurn(id, tenant, owner, false);
        assertThat(history.cancelTurn(id, tenant, owner)).isFalse();
        assertThatIllegalStateException().isThrownBy(() -> history.completeTurnOrThrow(id, tenant, owner));
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("COMPLETED");
        assertThat(messages.findById(head).orElseThrow().isTruncated()).isFalse();
    }

    @Test
    void stopBeforeAdmissionBlocksLateRequestsAndPreservesCommittedAnswers() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        String owner = thread.getOwnerId();
        String id = UUID.randomUUID().toString();
        assertThat(history.settleTurn(id, tenant, owner)).hasToString("STOPPED");
        assertThat(history.settleTurn(id, tenant, owner)).hasToString("STOPPED");
        assertThat(history.settleTurn(id, tenant, "other")).hasToString("UNCONFIRMED");
        assertThatThrownBy(() -> prepare(thread, id)).hasMessageContaining("Duplicate request_id");
        assertThatThrownBy(() -> turns.saveAndFlush(new ai.evacortex.nyravio.chat.ChatTurnRequest(
                id, thread.getId(), tenant, owner)))
                .isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("FAILED");
        String next = UUID.randomUUID().toString();
        prepare(thread, next);
        history.finishTurn(next, tenant, owner, true);
        assertThat(history.settleTurn(next, tenant, owner)).hasToString("COMPLETED");
        assertThat(history.settleTurn(next, "other", owner)).hasToString("UNCONFIRMED");
    }

    @Test
    void rolledBackCompletionAllowsCancellationAndRejectsLateFlushedAnswer() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        String owner = thread.getOwnerId();
        String id = UUID.randomUUID().toString();
        String user = prepare(thread, id).auxiliaryFields().get("nyravio.prepared_user_message_id");
        String answer = transaction.execute(status -> {
            var reply = messageService.createMessage(thread.getId(), tenant, owner, MessageRole.ASSISTANT,
                    "Response", null, null, null, user, null, null, null, null);
            history.completeTurnOrThrow(id, tenant, owner);
            turns.flush();
            assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("COMPLETED");
            status.setRollbackOnly();
            return reply.getId();
        });
        assertThat(messages.existsById(answer)).isFalse();
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("IN_PROGRESS");
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isEqualTo(user);
        assertThat(history.cancelTurn(id, tenant, owner)).isTrue();
        assertThat(history.cancelTurn(id, tenant, owner)).isTrue();
        assertThatIllegalStateException().isThrownBy(() -> transaction.executeWithoutResult(status -> {
            messageService.createMessage(thread.getId(), tenant, owner, MessageRole.ASSISTANT, "Late",
                    null, null, null, user, null, null, null, null);
            messages.flush();
            history.completeTurnOrThrow(id, tenant, owner);
        })).withMessageContaining("cancelled");
        history.finishTurn(id, tenant, owner, true);
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("FAILED");
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isEqualTo(user);
        assertThat(jdbc.queryForList("select id from chat_messages where thread_id = ?", String.class, thread.getId()))
                .containsExactly(user);
    }

    @Test
    void repeatedRecoveryRestoresEditedBranchWithoutOverwritingNewerTurn() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        String owner = thread.getOwnerId();
        var question = messageService.createMessage(thread.getId(), tenant, owner, MessageRole.USER,
                "Original", null, null, null, null, null, null, null, null);
        var reply = messageService.createMessage(thread.getId(), tenant, owner, MessageRole.ASSISTANT,
                "Answer", null, null, null, question.getId(), null, null, null, null);
        String id = UUID.randomUUID().toString();
        var edit = history.prepareTurn(thread.getId(), tenant, owner, "Replacement", id,
                "edit", question.getId(), reply.getId());
        assertThat(messages.findById(question.getId()).orElseThrow().isTruncated()).isTrue();
        assertThat(messages.findById(reply.getId()).orElseThrow().isTruncated()).isTrue();
        var partial = messageService.createMessage(thread.getId(), tenant, owner, MessageRole.ASSISTANT,
                "Partial", null, null, null, edit.userMessageId(), null, null, null, null);
        TenantContext.clear();
        recovery.recover();
        recovery.recover();
        assertThat(TenantContext.get()).isNull();
        TenantContext.set(tenant);
        assertThat(turns.findById(id).orElseThrow().getStatus()).isEqualTo("FAILED");
        assertThat(messages.findById(question.getId()).orElseThrow().isTruncated()).isFalse();
        assertThat(messages.findById(reply.getId()).orElseThrow().isTruncated()).isFalse();
        assertThat(messages.findById(edit.userMessageId()).orElseThrow().isTruncated()).isTrue();
        assertThat(messages.findById(partial.getId()).orElseThrow().isTruncated()).isTrue();
        var restored = threads.findById(thread.getId()).orElseThrow();
        assertThat(restored.getActiveHeadMessageId()).isEqualTo(reply.getId());
        String next = UUID.randomUUID().toString();
        String head = prepare(restored, next).auxiliaryFields().get("nyravio.prepared_user_message_id");
        history.finishTurn(id, tenant, owner, false);
        assertThat(threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId()).isEqualTo(head);
        assertThat(messages.findById(head).orElseThrow().getParentMessageId()).isEqualTo(reply.getId());
        history.finishTurn(next, tenant, owner, false);
    }
    private String block(String identifier, String text) {
        return "<antArtifact identifier=\"" + identifier + "\" type=\"code\">" + text + "</antArtifact>";
    }

    private Flux<StreamEvent> generate(ChatThread thread, String text) {
        return generate(thread, text, UUID.randomUUID().toString());
    }

    private Flux<StreamEvent> generate(ChatThread thread, String text, String requestId) {
        var request = prepare(threads.findById(thread.getId()).orElseThrow(), requestId);
        return handler.wrapWithPersistence(Flux.just(new StreamEvent.ContentDelta(text),
                new StreamEvent.FinishEvent(FinishReason.STOP, null)), request,
                thread.getTenantId(), thread.getOwnerId());
    }

    @Test void modelIdentifiersAreLocalButStreamAndVersionHandlesAreStable() {
        var first = fixture();
        String tenant = first.getTenantId();
        var other = users.save(new User(tenant, tenant + "-2@test.local", "Other", "$2a$04$dummy", Role.USER));
        var sameOwner = threads.save(new ChatThread(tenant, first.getOwnerId(), "Second", null, null, null));
        var differentOwner = threads.save(new ChatThread(tenant, other.getId(), "Third", null, null, null));
        generate(first, "Legacy answer").blockLast();
        var legacy = artifacts.saveArtifact(first.getId(), tenant, first.getOwnerId(),
                threads.findById(first.getId()).orElseThrow().getActiveHeadMessageId(),
                "plot", "code", "Legacy", null, "original");
        var handles = new java.util.HashSet<String>();
        for (var thread : java.util.List.of(first, sameOwner, differentOwner, fixture())) {
            TenantContext.set(thread.getTenantId());
            var events = generate(thread, block("plot", thread.getId())).ofType(StreamEvent.ArtifactEvent.class)
                    .collectList().block();
            var saved = artifacts.listByThread(thread.getId(), thread.getTenantId()).getFirst();
            assertThat(handles.add(saved.getArtifactId())).isTrue();
            assertThat(saved.getContent()).isEqualTo(thread.getId());
            assertThat(saved.getModelIdentifier()).isEqualTo("plot");
            assertThat(events).hasSize(3).allMatch(e -> e.artifactId().equals(saved.getArtifactId()));
            generate(thread, block("plot", "revision")).blockLast();
            assertThat(artifacts.getLatestArtifact(saved.getArtifactId(), thread.getTenantId()).getVersion())
                    .isEqualTo(saved.getVersion() + 1);
        }
        TenantContext.set(tenant);
        assertThat(artifacts.getArtifactVersion("plot", tenant, 1).getId()).isEqualTo(legacy.getId());
        assertThat(artifacts.getLatestArtifact("plot", tenant).getVersion()).isEqualTo(3);
    }

    @Test void concurrentEditRejectsEntireStaleAnswerAndPreservesRevisionChain() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        generate(thread, block("doc", "base")).blockLast();
        var base = artifacts.listByThread(thread.getId(), tenant).getFirst();
        String id = UUID.randomUUID().toString();
        var pending = generate(thread, block("another", "first") + block("doc", "obsolete"), id);
        artifacts.saveEdit(base, thread.getOwnerId(), "user changes");
        StepVerifier.create(pending).thenConsumeWhile(e -> true).expectError(ArtifactService.RevisionConflict.class).verify();
        history.finishTurn(id, tenant, thread.getOwnerId(), false);
        assertThat(artifacts.listByThread(thread.getId(), tenant)).singleElement().satisfies(row -> {
            assertThat(row.getContent()).isEqualTo("user changes");
            assertThat(row.getVersion()).isEqualTo(2);
        });
        generate(thread, block("doc", "merged")).blockLast();
        assertThat(artifacts.getLatestArtifact(base.getArtifactId(), tenant).getVersion()).isEqualTo(3);
    }

    @Test void incompleteAutomaticSourceAndIncompatibleTypeCannotReplaceDocument() {
        for (var large : java.util.List.of(true, false)) {
            var thread = fixture();
            String text = large ? "🌏".repeat(70000) : "original";
            generate(thread, block("doc", text)).blockLast();
            var base = artifacts.listByThread(thread.getId(), thread.getTenantId()).getFirst();
            var source = artifacts.selectedSource(thread.getId(), thread.getTenantId(), base.getArtifactId(), "1");
            if (large) assertThat(source.text()).contains("nextOffset=65536", "total=70000");
            var pending = generate(thread, block("doc", "replacement").replace("code", large ? "code" : "document"));
            StepVerifier.create(pending).thenConsumeWhile(e -> true).expectError(ArtifactService.RevisionConflict.class).verify();
            assertThat(artifacts.getLatestArtifact(base.getArtifactId(), thread.getTenantId()).getContent()).isEqualTo(text);
        }
    }

    @Test void malformedOrRepeatedNamesDoNotMergeBlocks() {
        var thread = fixture();
        generate(thread, block("plot", "a") + block("plot", "b") + block("", "c") + block("a/b", "d")).blockLast();
        var rows = artifacts.listByThread(thread.getId(), thread.getTenantId());
        assertThat(rows).extracting(a -> a.getContent()).containsExactlyInAnyOrder("a", "b", "c", "d");
        assertThat(rows).extracting(a -> a.getModelIdentifier()).doesNotHaveDuplicates().doesNotContain("", "a/b");
    }

    @Test void failedArtifactInsertRollsBackAnswerAndEarlierBlock() {
        var thread = fixture();
        var response = generate(thread, block("plot", "a") + block("broken", "b").replace("code", "x".repeat(65)));
        StepVerifier.create(response).thenConsumeWhile(e -> true).expectError().verify();
        assertThat(artifacts.listByThread(thread.getId(), thread.getTenantId())).isEmpty();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM chat_messages WHERE thread_id=? AND role='ASSISTANT'",
                Integer.class, thread.getId())).isZero();
    }

    @Test void providerPayloadUsesEditedArtifactFromSelectedBranchAndSkipsBinaryContent() {
        var thread = fixture();
        String tenant = thread.getTenantId();
        generate(thread, block("calc", "original")).blockLast();
        var first = artifacts.listByThread(thread.getId(), tenant).getFirst();
        artifacts.saveEdit(first, thread.getOwnerId(), "<button>Edited</button>");
        generate(thread, block("calc", "alternate") + block("photo", "secretBytes").replace("code", "image")).blockLast();
        var latest = artifacts.listByThread(thread.getId(), tenant);
        var references = artifacts.messageVersions(thread.getId(), tenant, latest);
        assertThat(references.get(first.getArtifactId())).extracting(r -> r.version())
                .containsExactlyInAnyOrder(2, 3);
        assertThat(references.get(first.getArtifactId())).anyMatch(r ->
                r.version() == 2 && r.messageId().equals(first.getMessageId()));
        var current = history.forNewUserMessage(thread.getId(), tenant, thread.getOwnerId(), "continue");
        assertThat(current.get(current.size() - 2).content()).contains("alternate", "photo")
                .doesNotContain("secretBytes", "Edited");
        assertThat(current).allMatch(e -> e.content() != null && !e.content().isBlank());
        var selected = threads.findById(thread.getId()).orElseThrow();
        selected.setActiveHeadMessageId(first.getMessageId());
        threads.save(selected);
        var request = prepare(selected, UUID.randomUUID().toString());
        var mapper = new tools.jackson.databind.ObjectMapper();
        for (LlmAdapter adapter : java.util.List.of(new OpenAiAdapter(mapper), new LocalAdapter(mapper),
                new AnthropicAdapter(mapper), new GoogleAdapter(mapper))) {
            var json = mapper.readTree(adapter.translateRequest(request, null));
            var assistant = json.has("messages") ? json.get("messages").get(1) : json.get("contents").get(1);
            assertThat(assistant.get("role").asString()).isIn("assistant", "model");
            assertThat(assistant.toString()).contains("calc", "Edited").doesNotContain("alternate", "original");
        }
    }

    @Test void textAndMultipleArtifactsShareOneBoundedAssistantEntry() {
        var thread = fixture();
        generate(thread, "Here" + block("a", "a".repeat(12000)) + block("b", "second")).blockLast();
        var entries = history.forNewUserMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(), "more");
        assertThat(entries.get(1).content()).startsWith("Here").contains("truncated", "second").hasSizeLessThan(9000);
    }

    @Test void blankBlocksAndUnclosedUpdatesCannotCreateVersions() {
        var thread = fixture();
        generate(thread, "Description" + block("plot", "good") + block("empty", "  ")).blockLast();
        generate(thread, "Keep text" + block("plot", "")).blockLast();
        var rows = artifacts.listByThread(thread.getId(), thread.getTenantId());
        assertThat(rows).hasSize(1);
        assertThat(rows.getFirst().getContent()).isEqualTo("good");
        assertThat(rows.getFirst().getVersion()).isOne();
        var head = threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId();
        assertThat(messages.findById(head).orElseThrow().getContent()).isEqualTo("Keep text");
        String requestId = UUID.randomUUID().toString();
        var incomplete = generate(thread, "Prefix" + block("plot", "")
                + block("other", "partial").replace("</antArtifact>", ""), requestId)
                .ofType(StreamEvent.FinishEvent.class).collectList().block();
        assertThat(incomplete).singleElement().satisfies(event -> {
            assertThat(event.reason()).isEqualTo(FinishReason.ERROR);
            assertThat(event.failure()).isEqualTo(StreamEvent.Failure.INCOMPLETE_ARTIFACT);
        });
        history.finishTurn(requestId, thread.getTenantId(), thread.getOwnerId(), false);
        assertThat(turns.findById(requestId).orElseThrow().getStatus()).isEqualTo("FAILED");
        var after = threads.findById(thread.getId()).orElseThrow().getActiveHeadMessageId();
        assertThat(messages.findById(after).orElseThrow().getContent()).isEqualTo("Question");
        assertThat(messages.findById(head).orElseThrow().getContent()).isEqualTo("Keep text");
        assertThat(artifacts.listByThread(thread.getId(), thread.getTenantId())).hasSize(1);
        StepVerifier.create(generate(thread, "  " + block("plot", " \n "))).thenConsumeWhile(e -> true)
                .expectError().verify();
        assertThat(artifacts.listByThread(thread.getId(), thread.getTenantId()).getFirst().getVersion()).isOne();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {true, false})
    void simultaneousKeepsConvergeAndRecoverAnUnreportedDispatch(boolean same) throws Exception {
        var thread = fixture();
        String tenant = thread.getTenantId(), owner = thread.getOwnerId(), chat = thread.getId();
        String id = UUID.randomUUID().toString();
        var prefix = history.prepareTurn(chat, tenant, owner, "Question", id, null, null,
                thread.getActiveHeadMessageId()).receipt();
        var early = prefix.append("First");
        var late = prefix.append(" second");
        for (String state : java.util.List.of("UNKNOWN", "SUCCEEDED", "CANCELLED")) {
            jdbc.update("""
                    INSERT INTO tool_execution_ledger
                    (id,tenant_id,actor_id,execution_id,tool_call_id,tool_name,payload_hash,state,created_at,updated_at)
                    VALUES (?,?,?,?,?,'external',?,?,now(),now())
                    """, UUID.randomUUID().toString(), tenant, owner, id, state, "synthetic-" + state, state);
        }
        assertThat(history.cancelTurn(id, tenant, owner)).isTrue();
        var barrier = new CyclicBarrier(2);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            java.util.function.Function<Boolean, Boolean> keep = longer -> {
                TenantContext.set(tenant);
                try {
                    barrier.await(10, TimeUnit.SECONDS);
                    return history.keepPartial(id, chat, tenant, owner,
                            longer ? "First second" : "First", longer ? late : early);
                } catch (Exception failure) {
                    throw new IllegalStateException(failure);
                } finally {
                    TenantContext.clear();
                }
            };
            var one = pool.submit(() -> keep.apply(false));
            var two = pool.submit(() -> keep.apply(!same));
            assertThat(java.util.List.of(one.get(), two.get())).containsExactlyInAnyOrder(true, same);
        }
        var saved = messages.findById(turns.findById(id).orElseThrow().keptMessageId()).orElseThrow();
        assertThat(saved.getMetadata()).contains("unknown", "completed", "cancelled").doesNotContain("synthetic");
        assertThat(jdbc.queryForObject("select count(*) from chat_messages where thread_id=? and finish_reason='partial'",
                Integer.class, chat)).isOne();
    }
}

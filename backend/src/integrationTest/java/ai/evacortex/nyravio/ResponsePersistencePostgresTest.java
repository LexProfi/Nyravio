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

import static org.assertj.core.api.Assertions.*;

import ai.evacortex.nyravio.agent.*;
import ai.evacortex.nyravio.chat.*;
import ai.evacortex.nyravio.identity.*;
import ai.evacortex.nyravio.llm.*;
import ai.evacortex.nyravio.tenant.*;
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
    @Autowired ChatCompletionHandler handler;
    @Autowired AgentTaskService tasks;
    @Autowired AgentTaskRepository taskRepository;
    @Autowired InstanceIdentity instance;
    @Autowired ArtifactService artifacts;
    @Autowired TransactionTemplate transaction;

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

    private ChatCompletionRequest prepare(ChatThread thread, String id) {
        var prepared = history.prepareTurn(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                "Question", id, null, null, thread.getActiveHeadMessageId());
        return new ChatCompletionRequest("registered-model", prepared.messages(), true,
                null, null, null, null, null, null, null,
                Map.of("chat_id", thread.getId(), "nyravio.request_id", id,
                        "nyravio.prepared_user_persisted", "true",
                        "nyravio.prepared_user_message_id", prepared.userMessageId()));
    }

    @Test void intermediateWritesRollbackTogetherAndCannotFollowCancellationOrReclaim() {
        ChatThread thread = fixture();
        AgentTask task = tasks.createTask(thread.getTenantId(), thread.getOwnerId(), thread.getId(), null,
                "registered-model", TaskExecutionMode.INLINE, 10, 300, 50);
        tasks.startTask(task, instance.getInstanceId(), Instant.now().plusSeconds(120));
        assertThatThrownBy(() -> tasks.persistMessages(task, null, null, () -> {
            messageService.createMessage(thread.getId(), thread.getTenantId(), thread.getOwnerId(),
                    MessageRole.ASSISTANT, "tool call", null, null, null, null, null, null, null, null);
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
}

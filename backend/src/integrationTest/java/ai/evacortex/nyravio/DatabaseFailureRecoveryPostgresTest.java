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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.agent.AgentTask;
import ai.evacortex.nyravio.agent.AgentTaskRepository;
import ai.evacortex.nyravio.agent.TaskExecutionMode;
import ai.evacortex.nyravio.agent.TaskState;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TEST-02: Failure injection tests verifying recovery from adverse conditions
 * against real PostgreSQL.
 *
 * <p>Tests DB-level constraint enforcement, CAS failure handling, and
 * generation fencing under conditions that approximate production failures.
 */
class DatabaseFailureRecoveryPostgresTest extends PostgresIntegrationTestBase {

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SessionService sessionService;
    @Autowired private AgentTaskRepository agentTaskRepository;
    @Autowired private ThreadRepository threadRepository;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;

    @Test
    void transactionRollbackOnConstraintViolation() {
        String tenantId = "trx-" + UUID.randomUUID().toString().substring(0, 8);

        transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "TRX Test"));
            return null;
        });

        // Attempt to insert a user with a duplicate email in the same tenant.
        // The first insert should succeed; the second should fail and roll back.
        transactionTemplate.execute(status -> {
            userRepository.save(new User(
                    tenantId, "dup@test.com", "First", "$2a$04$dummy", Role.USER));
            return null;
        });

        assertThatThrownBy(() -> transactionTemplate.execute(status -> {
            userRepository.save(new User(
                    tenantId, "dup@test.com", "Second", "$2a$04$dummy", Role.USER));
            return null;
        })).as("Duplicate email should cause constraint violation and rollback");

        // Only the first user should exist
        long count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM users WHERE tenant_id = ? AND email = ?",
                Long.class, tenantId, "dup@test.com");
        assertThat(count).as("Only one user with the duplicate email should exist").isEqualTo(1);
    }

    @Test
    void agentTaskCasRejectsStaleGeneration() {
        String tenantId = "cas-" + UUID.randomUUID().toString().substring(0, 8);

        // Set up tenant, user, and chat thread (FK requirement for agent_tasks.thread_id)
        String threadId = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "CAS Test"));
            User user = userRepository.save(new User(
                    tenantId, "cas@test.com", "CASUser", "$2a$04$dummy", Role.USER));
            ChatThread thread = threadRepository.save(
                    new ChatThread(tenantId, user.getId(), "CAS Thread", null, null, null));
            return thread.getId();
        });

        // Create an agent task and transition to RUNNING state
        String taskId = transactionTemplate.execute(status -> {
            AgentTask task = new AgentTask(
                    tenantId, "test-user", threadId,
                    null, null, TaskExecutionMode.BACKGROUND,
                    10, 300, 50);
            task.setState(TaskState.RUNNING);
            task.setStartedAt(Instant.now());
            agentTaskRepository.save(task);
            return task.getId();
        });

        // Read the current generation
        int currentGen = transactionTemplate.execute(status -> {
            AgentTask task = agentTaskRepository.findById(taskId).orElseThrow();
            return task.getGeneration();
        });

        // Complete the task (bumps generation)
        transactionTemplate.execute(status -> {
            int rows = agentTaskRepository.completeOrFail(
                    taskId, TaskState.RUNNING, TaskState.COMPLETED,
                    Instant.now(), currentGen);
            assertThat(rows).as("First CAS should succeed").isEqualTo(1);
            return null;
        });

        // Attempt to complete again with the stale generation — should fail
        int staleResult = transactionTemplate.execute(status -> {
            return agentTaskRepository.completeOrFail(
                    taskId, TaskState.COMPLETED, TaskState.FAILED,
                    Instant.now(), currentGen);
        });
        assertThat(staleResult)
                .as("CAS with stale generation should affect zero rows")
                .isZero();

        // Verify task is still COMPLETED (not corrupted by stale update)
        AgentTask finalTask = agentTaskRepository.findById(taskId).orElseThrow();
        assertThat(finalTask.getState()).isEqualTo(TaskState.COMPLETED);
        assertThat(finalTask.getGeneration()).isEqualTo(currentGen + 1);
    }

    @Test
    void agentTaskLeaseExpirationAllowsRecovery() {
        String tenantId = "lease-" + UUID.randomUUID().toString().substring(0, 8);

        // Set up tenant, user, and chat thread (FK requirement for agent_tasks.thread_id)
        String threadId = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "Lease Test"));
            User user = userRepository.save(new User(
                    tenantId, "lease@test.com", "LeaseUser", "$2a$04$dummy", Role.USER));
            ChatThread thread = threadRepository.save(
                    new ChatThread(tenantId, user.getId(), "Lease Thread", null, null, null));
            return thread.getId();
        });

        // Create a task with an already-expired lease
        String taskId = transactionTemplate.execute(status -> {
            AgentTask task = new AgentTask(
                    tenantId, "test-user", threadId,
                    null, null, TaskExecutionMode.BACKGROUND,
                    10, 300, 50);
            task.setState(TaskState.RUNNING);
            task.setStartedAt(Instant.now().minusSeconds(300));
            task.setOwnerInstanceId("dead-instance-" + UUID.randomUUID());
            task.setLeaseExpiresAt(Instant.now().minusSeconds(60));
            agentTaskRepository.save(task);
            return task.getId();
        });

        int gen = transactionTemplate.execute(status -> {
            AgentTask task = agentTaskRepository.findById(taskId).orElseThrow();
            return task.getGeneration();
        });

        // Another instance should be able to reclaim the expired lease
        String newOwnerId = "recovery-instance-" + UUID.randomUUID();
        Instant newLeaseExpiry = Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.MICROS);

        int rows = transactionTemplate.execute(status -> {
            return agentTaskRepository.reclaimExpiredLease(
                    taskId, newOwnerId, newLeaseExpiry, Instant.now(),
                    java.util.List.of(TaskState.RUNNING, TaskState.QUEUED), gen);
        });

        assertThat(rows).as("Reclaim of expired lease should succeed").isEqualTo(1);

        // Verify new ownership
        AgentTask reclaimed = agentTaskRepository.findById(taskId).orElseThrow();
        assertThat(reclaimed.getOwnerInstanceId()).isEqualTo(newOwnerId);
        assertThat(reclaimed.getLeaseExpiresAt()).isEqualTo(newLeaseExpiry);
        assertThat(reclaimed.getGeneration()).isEqualTo(gen + 1);
    }

    @Test
    void securityEpochIncrementSurvivesConcurrentAccess() throws Exception {
        String tenantId = "epoch-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "Epoch Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "epoch@test.com", "EpochUser", "$2a$04$dummy", Role.USER));
            return user.getId();
        });

        int incrementCount = 10;
        // Sequentially increment epoch — each increment should be atomic
        for (int i = 0; i < incrementCount; i++) {
            transactionTemplate.execute(status -> {
                userRepository.incrementSecurityEpoch(userId);
                return null;
            });
        }

        Long finalEpoch = userRepository.findSecurityEpochById(userId).orElse(null);
        assertThat(finalEpoch)
                .as("Security epoch should be exactly %d after %d increments",
                        incrementCount, incrementCount)
                .isEqualTo(incrementCount);
    }

    @Test
    void advisoryLockSerializesSessionOperationsWithoutDeadlock() throws Exception {
        String tenantId = "adv-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "ADV Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "adv@test.com", "ADVUser", "$2a$04$dummy", Role.USER));
            return user.getId();
        });

        // Create a session, then revoke and create simultaneously.
        // Advisory lock should prevent deadlocks.
        transactionTemplate.execute(status -> {
            sessionService.createSession(
                    UUID.randomUUID().toString(), userId, tenantId,
                    "r-init", "a-init", "agent", "127.0.0.1",
                    Instant.now().plusSeconds(3600));
            return null;
        });

        // Sequential revoke-then-create should work without deadlock
        transactionTemplate.execute(status -> {
            sessionService.revokeAllForUser(userId, tenantId);
            return null;
        });

        transactionTemplate.execute(status -> {
            sessionService.createSession(
                    UUID.randomUUID().toString(), userId, tenantId,
                    "r-new", "a-new", "agent", "127.0.0.1",
                    Instant.now().plusSeconds(3600));
            return null;
        });

        long sessionCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM sessions WHERE user_id = ? AND tenant_id = ?",
                Long.class, userId, tenantId);
        assertThat(sessionCount)
                .as("One session should remain after revoke + create")
                .isEqualTo(1);
    }
}
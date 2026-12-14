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

import ai.evacortex.nyravio.agent.AgentTask;
import ai.evacortex.nyravio.agent.AgentTaskRepository;
import ai.evacortex.nyravio.agent.AgentTaskService;
import ai.evacortex.nyravio.agent.TaskExecutionMode;
import ai.evacortex.nyravio.agent.TaskState;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.SessionRepository;
import ai.evacortex.nyravio.identity.SessionService;
import ai.evacortex.nyravio.identity.TokenRevocationRepository;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TEST-05: Multi-instance execution testing against shared PostgreSQL.
 *
 * <p>Verifies that distributed coordination mechanisms work correctly when
 * multiple backend instances share a single PostgreSQL database. Each test
 * simulates two (or more) independent instances operating concurrently,
 * using the database as the shared coordination layer.
 *
 * <p>Instance A is the {@code @SpringBootTest} context (via autowired services).
 * Instance B is simulated via direct database operations with a distinct
 * instance identity, reproducing the SQL that production code would execute.
 */
class MultiInstancePostgresTest extends PostgresIntegrationTestBase {

    private static final String INSTANCE_A = "instance-a-" + UUID.randomUUID().toString().substring(0, 8);
    private static final String INSTANCE_B = "instance-b-" + UUID.randomUUID().toString().substring(0, 8);

    @Test
    void committedCancellationStopsLiveWatcherAndInitializationFailureClosesQueuedTask() {
        String tenant = "cancel-" + UUID.randomUUID().toString().substring(0, 8);
        AgentTask task = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenant, "Cancellation test"));
            User user = userRepository.save(new User(tenant, tenant + "@test.local", "User", "$2a$04$dummy", Role.USER));
            ChatThread thread = threadRepository.save(new ChatThread(tenant, user.getId(), "Thread", null, null, null));
            return agentTaskRepository.save(new AgentTask(tenant, user.getId(), thread.getId(), null, null,
                    TaskExecutionMode.INLINE, 10, 300, 50));
        });
        ai.evacortex.nyravio.tenant.TenantContext.set(tenant);
        try {
            reactor.test.StepVerifier.create(agentTaskService.cancellationSignal(task, java.time.Duration.ofSeconds(30)))
                    .expectSubscription()
                    .then(() -> transactionTemplate.executeWithoutResult(status -> {
                        assertThat(agentTaskService.tryCancelTask(task.getId(), tenant, task.getOwnerId(), "Rollback")).isTrue();
                        status.setRollbackOnly();
                    }))
                    .expectNoEvent(java.time.Duration.ofMillis(100))
                    .then(() -> assertThat(agentTaskService.tryCancelTask(task.getId(), tenant, task.getOwnerId(), "Stop"))
                            .isTrue())
                    .expectError(java.util.concurrent.CancellationException.class)
                    .verify(java.time.Duration.ofSeconds(5));
            assertThat(agentTaskRepository.findById(task.getId()).orElseThrow().getState()).isEqualTo(TaskState.CANCELLED);
            AgentTask queued = agentTaskRepository.save(new AgentTask(tenant, task.getOwnerId(), task.getThreadId(),
                    null, null, TaskExecutionMode.INLINE, 10, 300, 50));
            agentTaskService.failInitialization(queued, "Startup failed");
            assertThat(agentTaskRepository.findById(queued.getId()).orElseThrow().getState()).isEqualTo(TaskState.FAILED);
        } finally {
            ai.evacortex.nyravio.tenant.TenantContext.clear();
        }
    }

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private SessionService sessionService;
    @Autowired private SessionRepository sessionRepository;
    @Autowired private TokenRevocationRepository tokenRevocationRepository;
    @Autowired private AgentTaskRepository agentTaskRepository;
    @Autowired private AgentTaskService agentTaskService;
    @Autowired private ThreadRepository threadRepository;
    @Autowired private TransactionTemplate transactionTemplate;
    @Autowired private JdbcTemplate jdbcTemplate;

    /**
     * Agent task claiming: two instances race to claim the same QUEUED task.
     * The CAS generation guard ensures exactly one wins and the other is
     * rejected without corrupting task state.
     */
    @Test
    void agentTaskClaimRaceIsResolvedByGeneration() throws Exception {
        String tenantId = "mi-claim-" + UUID.randomUUID().toString().substring(0, 8);
        String threadId = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "MI Claim Test"));
            User user = userRepository.save(new User(
                    tenantId, "mi-claim@test.com", "MIClaimUser", "$2a$04$dummy", Role.USER));
            return threadRepository.save(
                    new ChatThread(tenantId, user.getId(), "MI Thread", null, null, null)).getId();
        });

        // Create a QUEUED task with no owner
        String taskId = transactionTemplate.execute(status -> {
            AgentTask task = new AgentTask(
                    tenantId, "test-user", threadId,
                    null, null, TaskExecutionMode.BACKGROUND,
                    10, 300, 50);
            agentTaskRepository.save(task);
            return task.getId();
        });

        int gen = transactionTemplate.execute(status ->
                agentTaskRepository.findById(taskId).orElseThrow().getGeneration());

        // Two instances race to claim the task
        int threadCount = 2;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger wins = new AtomicInteger();
        String[] winnerIds = new String[1];

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < threadCount; i++) {
                final String instanceId = i == 0 ? INSTANCE_A : INSTANCE_B;
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        int rows = transactionTemplate.execute(status ->
                                agentTaskRepository.claimOwnership(
                                        taskId, instanceId,
                                        Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.MICROS),
                                        Instant.now(), gen));
                        if (rows > 0) {
                            wins.incrementAndGet();
                            winnerIds[0] = instanceId;
                        }
                    } catch (Exception e) {
                        // Expected — constraint violation or CAS rejection
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        assertThat(wins.get())
                .as("Exactly one instance must win the claim race")
                .isEqualTo(1);

        AgentTask claimed = agentTaskRepository.findById(taskId).orElseThrow();
        assertThat(claimed.getState()).isEqualTo(TaskState.RUNNING);
        assertThat(claimed.getOwnerInstanceId()).isEqualTo(winnerIds[0]);
        assertThat(claimed.getGeneration()).isEqualTo(gen + 1);
    }

    /**
     * Lease reclaim across instances: Instance A claims a task, its lease
     * expires, Instance B reclaims it. Verifies cross-instance recovery.
     */
    @Test
    void crossInstanceLeaseReclaimTransfersOwnership() {
        String tenantId = "mi-lease-" + UUID.randomUUID().toString().substring(0, 8);
        String threadId = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "MI Lease Test"));
            User user = userRepository.save(new User(
                    tenantId, "mi-lease@test.com", "MILeaseUser", "$2a$04$dummy", Role.USER));
            return threadRepository.save(
                    new ChatThread(tenantId, user.getId(), "MI Lease Thread", null, null, null)).getId();
        });

        // Instance A claims a task
        String taskId = transactionTemplate.execute(status -> {
            AgentTask task = new AgentTask(
                    tenantId, "test-user", threadId,
                    null, null, TaskExecutionMode.BACKGROUND,
                    10, 300, 50);
            task.setState(TaskState.RUNNING);
            task.setStartedAt(Instant.now().minusSeconds(300));
            task.setOwnerInstanceId(INSTANCE_A);
            task.setLeaseExpiresAt(Instant.now().minusSeconds(60)); // Already expired
            agentTaskRepository.save(task);
            return task.getId();
        });

        int gen = transactionTemplate.execute(status ->
                agentTaskRepository.findById(taskId).orElseThrow().getGeneration());

        // Instance B detects the expired lease and reclaims
        Instant newExpiry = Instant.now().plusSeconds(120).truncatedTo(ChronoUnit.MICROS);
        int rows = transactionTemplate.execute(status ->
                agentTaskRepository.reclaimExpiredLease(
                        taskId, INSTANCE_B, newExpiry, Instant.now(),
                        List.of(TaskState.RUNNING, TaskState.QUEUED), gen));

        assertThat(rows).as("Instance B reclaim should succeed").isEqualTo(1);

        AgentTask reclaimed = agentTaskRepository.findById(taskId).orElseThrow();
        assertThat(reclaimed.getOwnerInstanceId())
                .as("Ownership must transfer to Instance B")
                .isEqualTo(INSTANCE_B);
        assertThat(reclaimed.getGeneration())
                .as("Generation must be bumped after reclaim")
                .isEqualTo(gen + 1);
        assertThat(reclaimed.getLeaseExpiresAt()).isEqualTo(newExpiry);

        // Instance A's stale reclaim attempt must fail (generation already bumped)
        int staleRows = transactionTemplate.execute(status ->
                agentTaskRepository.reclaimExpiredLease(
                        taskId, INSTANCE_A,
                        Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.MICROS),
                        Instant.now(),
                        List.of(TaskState.RUNNING, TaskState.QUEUED), gen));

        assertThat(staleRows)
                .as("Instance A's stale reclaim must be rejected (wrong generation)")
                .isZero();
    }

    /**
     * Distributed JWT revocation: Instance A revokes all sessions for a user.
     * The token_revocations table (shared PostgreSQL) must be immediately
     * visible to Instance B's queries.
     */
    @Test
    void distributedJwtRevocationIsVisibleAcrossInstances() {
        String tenantId = "mi-jwt-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "MI JWT Test"));
            User user = userRepository.save(new User(
                    tenantId, "mi-jwt@test.com", "MIJwtUser", "$2a$04$dummy", Role.USER));

            Instant expires = Instant.now().plusSeconds(3600);
            sessionRepository.save(new ai.evacortex.nyravio.identity.Session(
                    user.getId(), tenantId,
                    "r-mi-1", "a-mi-1", "agent", "127.0.0.1", expires));
            sessionRepository.save(new ai.evacortex.nyravio.identity.Session(
                    user.getId(), tenantId,
                    "r-mi-2", "a-mi-2", "agent", "127.0.0.1", expires));
            return user.getId();
        });

        // Instance A revokes all sessions
        transactionTemplate.execute(status -> {
            sessionService.revokeAllForUser(userId, tenantId);
            return null;
        });

        // Instance B queries the shared token_revocations table
        // (simulating what TokenRevocationCacheService.refresh() would do)
        Long revokedCount = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM token_revocations "
                + "WHERE user_id = ? AND tenant_id = ?",
                Long.class, userId, tenantId);

        assertThat(revokedCount)
                .as("All 4 tokens (2 access + 2 refresh) must be visible in shared DB")
                .isEqualTo(4L);

        // Instance B can verify specific JTIs
        assertThat(tokenRevocationRepository.existsByJti("a-mi-1")).isTrue();
        assertThat(tokenRevocationRepository.existsByJti("r-mi-2")).isTrue();

        // All sessions must be deleted (Instance B sees empty session table)
        long remainingSessions = sessionRepository.countByUserIdAndTenantIdAndExpiresAtAfter(
                userId, tenantId, Instant.now());
        assertThat(remainingSessions)
                .as("No sessions should remain after cross-instance revocation")
                .isZero();
    }

    /**
     * Distributed security epoch: Instance A increments a user's epoch,
     * Instance B reads the updated value from the shared database.
     */
    @Test
    void distributedSecurityEpochIsConsistentAcrossInstances() {
        String tenantId = "mi-epoch-" + UUID.randomUUID().toString().substring(0, 8);
        String userId = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "MI Epoch Test"));
            User user = userRepository.save(new User(
                    tenantId, "mi-epoch@test.com", "MIEpochUser", "$2a$04$dummy", Role.USER));
            return user.getId();
        });

        // Instance A increments the security epoch 3 times
        for (int i = 0; i < 3; i++) {
            transactionTemplate.execute(status -> {
                userRepository.incrementSecurityEpoch(userId);
                return null;
            });
        }

        // Instance B reads the epoch from the shared database
        Long epoch = userRepository.findSecurityEpochById(userId).orElse(null);
        assertThat(epoch)
                .as("Instance B must see the epoch incremented 3 times by Instance A")
                .isEqualTo(3L);

        // Cross-verify via raw JDBC (simulating Instance B's direct DB read)
        Long rawEpoch = jdbcTemplate.queryForObject(
                "SELECT security_epoch FROM users WHERE id = ?",
                Long.class, userId);
        assertThat(rawEpoch).isEqualTo(3L);
    }

    /**
     * Startup recovery: Instance B starts up, discovers tasks owned by dead
     * Instance A (expired leases), and can reclaim them. This simulates the
     * scenario where an instance crashes and another takes over its work.
     */
    @Test
    void startupRecoveryReclainsOrphanedTasks() {
        String tenantId = "mi-recovery-" + UUID.randomUUID().toString().substring(0, 8);
        String threadId = transactionTemplate.execute(status -> {
            tenantRepository.save(new Tenant(tenantId, "MI Recovery Test"));
            User user = userRepository.save(new User(
                    tenantId, "mi-rec@test.com", "MIRecUser", "$2a$04$dummy", Role.USER));
            return threadRepository.save(
                    new ChatThread(tenantId, user.getId(), "MI Rec Thread", null, null, null)).getId();
        });

        // Instance A owned 3 tasks, all with expired leases
        List<String> taskIds = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            String taskId = transactionTemplate.execute(status -> {
                AgentTask task = new AgentTask(
                        tenantId, "test-user", threadId,
                        null, null, TaskExecutionMode.BACKGROUND,
                        10, 300, 50);
                task.setState(TaskState.RUNNING);
                task.setStartedAt(Instant.now().minusSeconds(600));
                task.setOwnerInstanceId(INSTANCE_A);
                task.setLeaseExpiresAt(Instant.now().minusSeconds(120));
                agentTaskRepository.save(task);
                return task.getId();
            });
            taskIds.add(taskId);
        }

        // Instance B performs startup recovery: reclaim all expired tasks
        for (String taskId : taskIds) {
            int gen = transactionTemplate.execute(status ->
                    agentTaskRepository.findById(taskId).orElseThrow().getGeneration());

            int rows = transactionTemplate.execute(status ->
                    agentTaskRepository.reclaimExpiredLease(
                            taskId, INSTANCE_B,
                            Instant.now().plusSeconds(60).truncatedTo(ChronoUnit.MICROS),
                            Instant.now(),
                            List.of(TaskState.RUNNING, TaskState.QUEUED), gen));

            assertThat(rows)
                    .as("Instance B should reclaim orphaned task %s", taskId)
                    .isEqualTo(1);
        }

        // All tasks should now be owned by Instance B
        for (String taskId : taskIds) {
            AgentTask task = agentTaskRepository.findById(taskId).orElseThrow();
            assertThat(task.getOwnerInstanceId())
                    .as("Task %s must be owned by Instance B after recovery", taskId)
                    .isEqualTo(INSTANCE_B);
        }
    }
}

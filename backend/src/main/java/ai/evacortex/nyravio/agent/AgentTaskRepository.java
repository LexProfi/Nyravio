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
package ai.evacortex.nyravio.agent;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AgentTaskRepository extends JpaRepository<AgentTask, String> {

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from AgentTask t where t.id = :id and t.tenantId = :tenant and t.ownerId = :owner")
    Optional<AgentTask> lockOwned(@Param("id") String id, @Param("tenant") String tenant,
                                @Param("owner") String owner);

    Optional<AgentTask> findByIdAndTenantId(String id, String tenantId);

    Optional<AgentTask> findByIdAndTenantIdAndOwnerId(String id, String tenantId, String ownerId);

    List<AgentTask> findByThreadIdAndTenantIdOrderByCreatedAtDesc(
            String threadId, String tenantId, Pageable pageable);

    Page<AgentTask> findByTenantIdAndOwnerIdAndStateInOrderByCreatedAtDesc(
            String tenantId, String ownerId, Collection<TaskState> states,
            Pageable pageable);

    Page<AgentTask> findByTenantIdAndOwnerIdOrderByCreatedAtDesc(
            String tenantId, String ownerId, Pageable pageable);

    Page<AgentTask> findByTenantIdAndOwnerIdAndStateOrderByCreatedAtDesc(
            String tenantId, String ownerId, TaskState state, Pageable pageable);

    boolean existsByThreadIdAndStateIn(String threadId, Collection<TaskState> states);

    /** Finds the most recent task per thread for the given thread IDs. */
    @Query("SELECT t FROM AgentTask t WHERE t.threadId IN :threadIds "
            + "AND t.createdAt = (SELECT MAX(t2.createdAt) FROM AgentTask t2 "
            + "WHERE t2.threadId = t.threadId)")
    List<AgentTask> findLatestByThreadIdIn(@Param("threadIds") Collection<String> threadIds);

    /**
     * Finds tasks across all tenants in the given states, bounded by page size.
     * Used by the recovery scheduler to detect orphaned/stale tasks.
     */
    List<AgentTask> findByStateIn(Collection<TaskState> states, Pageable pageable);

    /**
     * Finds orphaned tasks for a specific instance: tasks owned by the given
     * instance (which just restarted), plus unowned tasks (QUEUED with no owner).
     * Used by instance-scoped startup recovery.
     */
    @Query("SELECT t FROM AgentTask t WHERE t.state IN :states "
            + "AND (t.ownerInstanceId = :instanceId OR t.ownerInstanceId IS NULL)")
    List<AgentTask> findOrphanedForInstance(
            @Param("states") Collection<TaskState> states,
            @Param("instanceId") String instanceId,
            Pageable pageable);

    /**
     * Finds stale tasks directly in the database. A task is stale if its
     * reference time (startedAt, or createdAt if not started) plus
     * maxWallClockSeconds plus graceSeconds is before the cutoff instant.
     *
     * <p>Uses keyset pagination (id > lastId) for stability when concurrent
     * state transitions modify the result set during iteration.
     */
    @Query("SELECT t FROM AgentTask t WHERE t.state IN :states "
            + "AND t.id > :lastId "
            + "AND ("
            + "  (t.startedAt IS NOT NULL AND t.startedAt < :cutoff) "
            + "  OR "
            + "  (t.startedAt IS NULL AND t.createdAt < :cutoff)"
            + ") ORDER BY t.id ASC")
    List<AgentTask> findStaleTasks(@Param("states") Collection<TaskState> states,
                                   @Param("cutoff") Instant cutoff,
                                   @Param("lastId") String lastId,
                                   Pageable pageable);

    /**
     * Atomic state transition: updates the task state only if the current
     * state matches {@code expectedState}. Returns the number of rows
     * affected (0 = race condition or invalid transition, 1 = success).
     */
    @Modifying
    @Query("UPDATE AgentTask t SET t.state = :newState, t.updatedAt = :now, "
            + "t.generation = t.generation + 1 "
            + "WHERE t.id = :taskId AND t.state = :expectedState "
            + "AND t.generation = :expectedGen")
    int transitionState(@Param("taskId") String taskId,
                        @Param("expectedState") TaskState expectedState,
                        @Param("newState") TaskState newState,
                        @Param("now") Instant now,
                        @Param("expectedGen") int expectedGen);

    @Modifying
    @Query("UPDATE AgentTask t SET t.state = :newState, t.completedAt = :now, "
            + "t.updatedAt = :now, t.generation = t.generation + 1 "
            + "WHERE t.id = :taskId AND t.state = :expectedState "
            + "AND t.generation = :expectedGen")
    int completeOrFail(@Param("taskId") String taskId,
                       @Param("expectedState") TaskState expectedState,
                       @Param("newState") TaskState newState,
                       @Param("now") Instant now,
                       @Param("expectedGen") int expectedGen);

    @Modifying
    @Query("UPDATE AgentTask t SET t.state = 'FAILED', t.completedAt = :now, "
            + "t.updatedAt = :now, t.errorDetail = :error, "
            + "t.generation = t.generation + 1 "
            + "WHERE t.id = :taskId AND t.state = :expectedState "
            + "AND t.generation = :expectedGen")
    int failWithError(@Param("taskId") String taskId,
                      @Param("expectedState") TaskState expectedState,
                      @Param("error") String error,
                      @Param("now") Instant now,
                      @Param("expectedGen") int expectedGen);

    @Modifying
    @Query("UPDATE AgentTask t SET t.iterationCount = t.iterationCount + 1 "
            + "WHERE t.id = :taskId")
    void incrementIterationCount(@Param("taskId") String taskId);

    @Modifying
    @Query("UPDATE AgentTask t SET t.totalToolCalls = t.totalToolCalls + :count "
            + "WHERE t.id = :taskId")
    void incrementToolCalls(@Param("taskId") String taskId,
                            @Param("count") int count);

    @Modifying
    @Query("UPDATE AgentTask t SET t.totalInputTokens = t.totalInputTokens + coalesce(:input, 0), "
            + "t.totalOutputTokens = t.totalOutputTokens + coalesce(:output, 0), "
            + "t.usageCalls = t.usageCalls + 1, "
            + "t.inputReports = t.inputReports + case when cast(:input as integer) is null then 0 else 1 end, "
            + "t.outputReports = t.outputReports + case when cast(:output as integer) is null then 0 else 1 end "
            + "WHERE t.id = :taskId")
    void addTokenUsage(@Param("taskId") String taskId,
                       @Param("input") Integer input,
                       @Param("output") Integer output);

    @Modifying
    @Query("UPDATE AgentTask t SET t.state = 'CANCELLED', t.completedAt = :now, "
            + "t.updatedAt = :now, t.cancellationReason = :reason, "
            + "t.generation = t.generation + 1 "
            + "WHERE t.id = :taskId AND t.state IN :activeStates "
            + "AND t.generation = :expectedGen")
    int cancelFromActive(@Param("taskId") String taskId,
                         @Param("activeStates") Collection<TaskState> activeStates,
                         @Param("reason") String reason,
                         @Param("now") Instant now,
                         @Param("expectedGen") int expectedGen);

    @Modifying
    @Query("DELETE FROM AgentTask t WHERE t.state IN :states "
            + "AND t.completedAt IS NOT NULL AND t.completedAt < :before")
    int deleteTerminalBefore(@Param("states") Collection<TaskState> states,
                             @Param("before") Instant before);

    /**
     * Claims ownership of a QUEUED task for the given instance. Only tasks
     * without an owner are claimable. Sets state to RUNNING, assigns
     * ownership and lease expiry atomically.
     */
    @Modifying
    @Query("UPDATE AgentTask t SET t.state = 'RUNNING', t.ownerInstanceId = :instanceId, "
            + "t.leaseExpiresAt = :leaseExpiry, t.startedAt = :now, t.updatedAt = :now, "
            + "t.generation = t.generation + 1 "
            + "WHERE t.id = :taskId AND t.state = 'QUEUED' "
            + "AND t.ownerInstanceId IS NULL AND t.generation = :expectedGen")
    int claimOwnership(@Param("taskId") String taskId,
                       @Param("instanceId") String instanceId,
                       @Param("leaseExpiry") Instant leaseExpiry,
                       @Param("now") Instant now,
                       @Param("expectedGen") int expectedGen);

    /**
     * Renews the lease for a task owned by the given instance.
     */
    @Modifying
    @Query("UPDATE AgentTask t SET t.leaseExpiresAt = :newExpiry, t.updatedAt = :now "
            + "WHERE t.id = :taskId AND t.ownerInstanceId = :instanceId "
            + "AND t.state IN :activeStates")
    int renewLease(@Param("taskId") String taskId,
                   @Param("instanceId") String instanceId,
                   @Param("newExpiry") Instant newExpiry,
                   @Param("now") Instant now,
                   @Param("activeStates") Collection<TaskState> activeStates);

    /**
     * Finds tasks with expired leases in active states — candidates for
     * recovery by another instance.
     */
    @Query("SELECT t FROM AgentTask t WHERE t.state IN :states "
            + "AND t.leaseExpiresAt IS NOT NULL AND t.leaseExpiresAt < :now "
            + "ORDER BY t.leaseExpiresAt ASC")
    List<AgentTask> findWithExpiredLease(@Param("states") Collection<TaskState> states,
                                         @Param("now") Instant now,
                                         Pageable pageable);

    /**
     * Reclaims an expired-lease task for a new owner instance. Only succeeds
     * if the lease is still expired (no concurrent renewal).
     */
    @Modifying
    @Query("UPDATE AgentTask t SET t.ownerInstanceId = :instanceId, "
            + "t.leaseExpiresAt = :newExpiry, t.updatedAt = :now, "
            + "t.generation = t.generation + 1 "
            + "WHERE t.id = :taskId AND t.leaseExpiresAt < :now "
            + "AND t.state IN :activeStates AND t.generation = :expectedGen")
    int reclaimExpiredLease(@Param("taskId") String taskId,
                            @Param("instanceId") String instanceId,
                            @Param("newExpiry") Instant newExpiry,
                            @Param("now") Instant now,
                            @Param("activeStates") Collection<TaskState> activeStates,
                            @Param("expectedGen") int expectedGen);
}

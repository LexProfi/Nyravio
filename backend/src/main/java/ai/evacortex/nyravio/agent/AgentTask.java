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

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "agent_tasks")
public class AgentTask {

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @NotNull
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @NotNull
    @Column(name = "owner_id", nullable = false, length = 255)
    private String ownerId;

    @NotNull
    @Column(name = "thread_id", nullable = false, length = 255)
    private String threadId;

    @Column(name = "parent_message_id", length = 255)
    private String parentMessageId;

    @Column(name = "model_id", length = 255)
    private String modelId;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private TaskState state;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "execution_mode", nullable = false, length = 16)
    private TaskExecutionMode executionMode;

    @Column(name = "iteration_count", nullable = false)
    private int iterationCount;

    @Column(name = "total_tool_calls", nullable = false)
    private int totalToolCalls;

    @Column(name = "max_iterations", nullable = false)
    private int maxIterations;

    @Column(name = "max_wall_clock_seconds", nullable = false)
    private long maxWallClockSeconds;

    @Column(name = "max_tool_calls", nullable = false)
    private int maxToolCalls;

    @Column(name = "total_input_tokens", nullable = false)
    private long totalInputTokens;

    @Column(name = "total_output_tokens", nullable = false)
    private long totalOutputTokens;

    @Column(name = "usage_calls", nullable = false)
    private int usageCalls;

    @Column(name = "input_reports", nullable = false)
    private int inputReports;

    @Column(name = "output_reports", nullable = false)
    private int outputReports;

    public enum UsageCoverage { UNAVAILABLE, PARTIAL, COMPLETE }

    boolean hasInputReport() { return inputReports > 0; }
    boolean hasOutputReport() { return outputReports > 0; }
    UsageCoverage inputUsage() { return coverage(inputReports, totalInputTokens); }
    UsageCoverage outputUsage() { return coverage(outputReports, totalOutputTokens); }

    private UsageCoverage coverage(int reports, long known) {
        if (reports == 0 && known == 0) return UsageCoverage.UNAVAILABLE;
        return reports > 0 && reports == usageCalls ? UsageCoverage.COMPLETE : UsageCoverage.PARTIAL;
    }

    @Column(name = "cancellation_reason", columnDefinition = "TEXT")
    private String cancellationReason;

    @Column(name = "error_detail", columnDefinition = "TEXT")
    private String errorDetail;

    @Column(name = "generation", nullable = false)
    private int generation;

    @Column(name = "owner_instance_id")
    private String ownerInstanceId;

    @Column(name = "lease_expires_at")
    private Instant leaseExpiresAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @NotNull
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @NotNull
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected AgentTask() {}

    public AgentTask(String tenantId, String ownerId, String threadId,
                     String parentMessageId, String modelId,
                     TaskExecutionMode executionMode,
                     int maxIterations, long maxWallClockSeconds,
                     int maxToolCalls) {
        this.id = UUID.randomUUID().toString();
        this.tenantId = tenantId;
        this.ownerId = ownerId;
        this.threadId = threadId;
        this.parentMessageId = parentMessageId;
        this.modelId = modelId;
        this.state = TaskState.QUEUED;
        this.executionMode = executionMode;
        this.iterationCount = 0;
        this.totalToolCalls = 0;
        this.totalInputTokens = 0;
        this.totalOutputTokens = 0;
        this.maxIterations = maxIterations;
        this.maxWallClockSeconds = maxWallClockSeconds;
        this.maxToolCalls = maxToolCalls;
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
        if (this.updatedAt == null) {
            this.updatedAt = this.createdAt;
        }
    }

    @PreUpdate
    void onPreUpdate() {
        this.updatedAt = Instant.now();
    }

    public String getId() { return id; }
    public String getTenantId() { return tenantId; }
    public String getOwnerId() { return ownerId; }
    public String getThreadId() { return threadId; }
    public String getParentMessageId() { return parentMessageId; }
    public String getModelId() { return modelId; }

    public TaskState getState() { return state; }

    public void setState(TaskState state) { this.state = state; }

    public TaskExecutionMode getExecutionMode() { return executionMode; }

    public int getIterationCount() { return iterationCount; }

    public void setIterationCount(int iterationCount) {
        this.iterationCount = iterationCount;
    }

    public int getTotalToolCalls() { return totalToolCalls; }

    public void setTotalToolCalls(int totalToolCalls) {
        this.totalToolCalls = totalToolCalls;
    }

    public int getMaxIterations() { return maxIterations; }
    public long getMaxWallClockSeconds() { return maxWallClockSeconds; }
    public int getMaxToolCalls() { return maxToolCalls; }

    public long getTotalInputTokens() { return totalInputTokens; }

    public void setTotalInputTokens(long totalInputTokens) {
        this.totalInputTokens = totalInputTokens;
    }

    public long getTotalOutputTokens() { return totalOutputTokens; }

    public void setTotalOutputTokens(long totalOutputTokens) {
        this.totalOutputTokens = totalOutputTokens;
    }

    public String getCancellationReason() { return cancellationReason; }

    public void setCancellationReason(String cancellationReason) {
        this.cancellationReason = cancellationReason;
    }

    public String getErrorDetail() { return errorDetail; }

    public void setErrorDetail(String errorDetail) {
        this.errorDetail = errorDetail;
    }

    public int getGeneration() { return generation; }

    public void setGeneration(int generation) {
        this.generation = generation;
    }

    public String getOwnerInstanceId() { return ownerInstanceId; }

    public void setOwnerInstanceId(String ownerInstanceId) {
        this.ownerInstanceId = ownerInstanceId;
    }

    public Instant getLeaseExpiresAt() { return leaseExpiresAt; }

    public void setLeaseExpiresAt(Instant leaseExpiresAt) {
        this.leaseExpiresAt = leaseExpiresAt;
    }

    public Instant getStartedAt() { return startedAt; }

    public void setStartedAt(Instant startedAt) {
        this.startedAt = startedAt;
    }

    public Instant getCompletedAt() { return completedAt; }

    public void setCompletedAt(Instant completedAt) {
        this.completedAt = completedAt;
    }

    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AgentTask other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "AgentTask{id='" + id + "', tenantId='" + tenantId
                + "', state=" + state + ", mode=" + executionMode + "}";
    }
}

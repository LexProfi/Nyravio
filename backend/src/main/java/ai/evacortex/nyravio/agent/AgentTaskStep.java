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
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "agent_task_steps")
public class AgentTaskStep {

    private static final int SUMMARY_MAX_LENGTH = 500;

    @Id
    @Column(nullable = false, length = 36)
    private String id;

    @Column(name = "task_id", nullable = false, length = 36)
    private String taskId;

    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "step_number", nullable = false)
    private int stepNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "step_type", nullable = false, length = 32)
    private TaskStepType stepType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private TaskStepStatus status;

    @Column(name = "tool_name", length = 255)
    private String toolName;

    @Column(name = "arguments_summary", columnDefinition = "TEXT")
    private String argumentsSummary;

    @Column(name = "result_summary", columnDefinition = "TEXT")
    private String resultSummary;

    @Column(columnDefinition = "TEXT")
    private String content;

    @Column(name = "error_detail", columnDefinition = "TEXT")
    private String errorDetail;

    @Column(name = "duration_ms")
    private Long durationMs;

    @Column(name = "input_tokens")
    private Integer inputTokens;

    @Column(name = "output_tokens")
    private Integer outputTokens;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AgentTaskStep() {}

    public AgentTaskStep(String taskId, String tenantId, int stepNumber,
                         TaskStepType stepType, TaskStepStatus status) {
        this.id = UUID.randomUUID().toString();
        this.taskId = taskId;
        this.tenantId = tenantId;
        this.stepNumber = stepNumber;
        this.stepType = stepType;
        this.status = status;
        this.startedAt = Instant.now();
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public static String truncate(String value) {
        if (value == null || value.length() <= SUMMARY_MAX_LENGTH) {
            return value;
        }
        return value.substring(0, SUMMARY_MAX_LENGTH - 3) + "...";
    }

    public String getId() { return id; }
    public String getTaskId() { return taskId; }
    public String getTenantId() { return tenantId; }
    public int getStepNumber() { return stepNumber; }
    public TaskStepType getStepType() { return stepType; }

    public TaskStepStatus getStatus() { return status; }

    public void setStatus(TaskStepStatus status) { this.status = status; }

    public String getToolName() { return toolName; }

    public void setToolName(String toolName) { this.toolName = toolName; }

    public String getArgumentsSummary() { return argumentsSummary; }

    public void setArgumentsSummary(String argumentsSummary) {
        this.argumentsSummary = truncate(argumentsSummary);
    }

    public String getResultSummary() { return resultSummary; }

    public void setResultSummary(String resultSummary) {
        this.resultSummary = truncate(resultSummary);
    }

    public String getContent() { return content; }

    public void setContent(String content) { this.content = content; }

    public String getErrorDetail() { return errorDetail; }

    public void setErrorDetail(String errorDetail) {
        this.errorDetail = errorDetail;
    }

    public Long getDurationMs() { return durationMs; }

    public void setDurationMs(Long durationMs) {
        this.durationMs = durationMs;
    }

    public Integer getInputTokens() { return inputTokens; }

    public void setInputTokens(Integer inputTokens) {
        this.inputTokens = inputTokens;
    }

    public Integer getOutputTokens() { return outputTokens; }

    public void setOutputTokens(Integer outputTokens) {
        this.outputTokens = outputTokens;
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

    public void markCompleted() {
        this.status = TaskStepStatus.COMPLETED;
        this.completedAt = Instant.now();
        if (this.startedAt != null) {
            this.durationMs = completedAt.toEpochMilli() - startedAt.toEpochMilli();
        }
    }

    public void markFailed(String error) {
        this.status = TaskStepStatus.FAILED;
        this.errorDetail = error;
        this.completedAt = Instant.now();
        if (this.startedAt != null) {
            this.durationMs = completedAt.toEpochMilli() - startedAt.toEpochMilli();
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AgentTaskStep other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "AgentTaskStep{id='" + id + "', taskId='" + taskId
                + "', step=" + stepNumber + ", type=" + stepType
                + ", status=" + status + "}";
    }
}

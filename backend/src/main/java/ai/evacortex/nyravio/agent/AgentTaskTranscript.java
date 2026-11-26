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
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.validation.constraints.NotNull;
import java.time.Instant;

@Entity
@Table(name = "agent_task_transcripts")
public class AgentTaskTranscript {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull
    @Column(name = "task_id", nullable = false, length = 36)
    private String taskId;

    @NotNull
    @Column(name = "tenant_id", nullable = false, length = 128)
    private String tenantId;

    @Column(name = "sequence_number", nullable = false)
    private int sequenceNumber;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, length = 50)
    private TranscriptEntryType entryType;

    @Column(name = "payload", columnDefinition = "TEXT")
    private String payload;

    @NotNull
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected AgentTaskTranscript() {}

    public AgentTaskTranscript(String taskId, String tenantId, int sequenceNumber,
                               TranscriptEntryType entryType, String payload) {
        this.taskId = taskId;
        this.tenantId = tenantId;
        this.sequenceNumber = sequenceNumber;
        this.entryType = entryType;
        this.payload = payload;
    }

    @PrePersist
    void onPrePersist() {
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public Long getId() { return id; }
    public String getTaskId() { return taskId; }
    public String getTenantId() { return tenantId; }
    public int getSequenceNumber() { return sequenceNumber; }
    public TranscriptEntryType getEntryType() { return entryType; }
    public String getPayload() { return payload; }
    public Instant getCreatedAt() { return createdAt; }
}

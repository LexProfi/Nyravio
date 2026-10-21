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
package ai.evacortex.nyravio.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "message_versions")
public class MessageVersion {

    @Id
    @Column(nullable = false, length = 255)
    private String id;

    @Column(name = "message_id", nullable = false, length = 255)
    private String messageId;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String content;

    @Column(name = "version_number", nullable = false)
    private int versionNumber;

    @Column(name = "edited_at", nullable = false)
    private Instant editedAt;

    protected MessageVersion() {}

    public MessageVersion(String messageId, String content, int versionNumber) {
        this.id = UUID.randomUUID().toString();
        this.messageId = messageId;
        this.content = content;
        this.versionNumber = versionNumber;
        this.editedAt = Instant.now();
    }

    @PrePersist
    void onPrePersist() {
        if (this.id == null) {
            this.id = UUID.randomUUID().toString();
        }
        if (this.editedAt == null) {
            this.editedAt = Instant.now();
        }
    }

    public String getId() { return id; }
    public String getMessageId() { return messageId; }
    public String getContent() { return content; }
    public int getVersionNumber() { return versionNumber; }
    public Instant getEditedAt() { return editedAt; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MessageVersion other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "MessageVersion{id='" + id + "', messageId='" + messageId
                + "', version=" + versionNumber + "}";
    }
}

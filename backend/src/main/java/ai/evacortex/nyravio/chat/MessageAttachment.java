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
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Objects;

@Entity
@Table(name = "message_attachments")
public class MessageAttachment {

    @EmbeddedId
    private MessageAttachmentId id;

    @Column(name = "display_order", nullable = false)
    private int displayOrder;

    protected MessageAttachment() {}

    public MessageAttachment(String messageId, String fileId, int displayOrder) {
        this.id = new MessageAttachmentId(messageId, fileId);
        this.displayOrder = displayOrder;
    }

    public MessageAttachmentId getId() { return id; }
    public String getMessageId() { return id.getMessageId(); }
    public String getFileId() { return id.getFileId(); }
    public int getDisplayOrder() { return displayOrder; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MessageAttachment other)) return false;
        return Objects.equals(id, other.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }
}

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
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class MessageAttachmentId implements Serializable {

    @Column(name = "message_id")
    private String messageId;

    @Column(name = "file_id")
    private String fileId;

    protected MessageAttachmentId() {}

    public MessageAttachmentId(String messageId, String fileId) {
        this.messageId = messageId;
        this.fileId = fileId;
    }

    public String getMessageId() { return messageId; }
    public String getFileId() { return fileId; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof MessageAttachmentId other)) return false;
        return Objects.equals(messageId, other.messageId)
                && Objects.equals(fileId, other.fileId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(messageId, fileId);
    }
}

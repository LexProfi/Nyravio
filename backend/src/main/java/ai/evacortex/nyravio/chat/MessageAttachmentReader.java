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

import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;

@Service
class MessageAttachmentReader {
    private final MessageAttachmentRepository attachmentRepository;
    private final FileUploadRepository fileUploadRepository;

    MessageAttachmentReader(MessageAttachmentRepository attachmentRepository, FileUploadRepository fileUploadRepository) {
        this.attachmentRepository = attachmentRepository;
        this.fileUploadRepository = fileUploadRepository;
    }

    /** Callers supply only message IDs from an already authorized page. */
    Map<String, List<AttachmentInfo>> forMessages(Set<String> messageIds, String tenantId) {
        if (messageIds.isEmpty()) return Map.of();

        List<MessageAttachment> allAttachments =
                attachmentRepository.findAllByIdMessageIdInOrderByDisplayOrderAsc(
                        messageIds, PageRequest.of(0, 5_000));
        if (allAttachments.isEmpty()) {
            return Map.of();
        }

        Set<String> fileIds = allAttachments.stream()
                .map(MessageAttachment::getFileId)
                .collect(Collectors.toSet());
        Map<String, FileUpload> filesById = fileUploadRepository
                .findAllByIdInAndTenantIdAndStatus(fileIds, tenantId,
                        FileUploadStatus.READY)
                .stream()
                .collect(Collectors.toMap(FileUpload::getId, f -> f,
                        (a, b) -> a));

        Map<String, List<AttachmentInfo>> result = new HashMap<>();
        for (MessageAttachment ma : allAttachments) {
            FileUpload file = filesById.get(ma.getFileId());
            if (file == null) continue;
            result.computeIfAbsent(ma.getMessageId(),
                            k -> new ArrayList<>())
                    .add(new AttachmentInfo(
                            file.getId(),
                            file.getOriginalFilename(),
                            file.getFileSize(),
                            file.getContentType()));
        }
        return result;
    }
}

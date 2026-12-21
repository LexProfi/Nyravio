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
package ai.evacortex.nyravio.imagegen;

import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.storage.FileStorageService;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
class GeneratedImageService {
    record Content(byte[] bytes, String mimeType) {}
    enum Deletion { MISSING, FORBIDDEN, DELETED }

    private static final Logger log = LoggerFactory.getLogger(GeneratedImageService.class);
    private final GeneratedImageRepository images;
    private final FileStorageService storage;
    private final ThreadService threads;

    GeneratedImageService(GeneratedImageRepository images, FileStorageService storage, ThreadService threads) {
        this.images = images;
        this.storage = storage;
        this.threads = threads;
    }

    Optional<Content> read(String imageId, String tenantId, String userId) {
        return images.findByIdAndTenantId(imageId, tenantId)
                .filter(image -> image.getUserId().equals(userId))
                .flatMap(image -> storage.read(image.getStorageReference())
                        .map(bytes -> new Content(bytes, image.getMimeType())));
    }

    GeneratedImageListResponse listByThread(String threadId, String tenantId, String userId, int page, int size) {
        threads.getThread(threadId, tenantId, userId);
        var window = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, 100));
        var result = images.findAllByTenantIdAndThreadIdAndUserIdOrderByCreatedAtDesc(
                tenantId, threadId, userId, window);
        return new GeneratedImageListResponse(result.getContent().stream().map(GeneratedImageDto::from).toList(),
                (int) result.getTotalElements());
    }

    Deletion delete(String imageId, String tenantId, String userId) {
        var image = images.findByIdAndTenantId(imageId, tenantId).orElse(null);
        if (image == null) return Deletion.MISSING;
        if (!image.getUserId().equals(userId)) return Deletion.FORBIDDEN;

        String path = image.getStorageReference();
        images.delete(image);
        // The repository transaction has committed unless it joined an enclosing transaction.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    deleteFile(path);
                }
            });
        } else {
            deleteFile(path);
        }
        return Deletion.DELETED;
    }

    private void deleteFile(String path) {
        try {
            storage.delete(path);
        } catch (RuntimeException failure) {
            log.warn("Failed to delete storage file after DB removal: {}", path, failure);
        }
    }
}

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

import ai.evacortex.nyravio.storage.FileStorageService;
import java.util.Optional;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
class GeneratedImageService {
    record Content(byte[] bytes, String mimeType) {}
    enum Deletion { MISSING, FORBIDDEN, DELETED }

    private final GeneratedImageRepository images;
    private final FileStorageService storage;
    private final ImageAccess access;
    private final ImageStorage cleanup;

    GeneratedImageService(GeneratedImageRepository images, FileStorageService storage, ImageAccess access, ImageStorage cleanup) {
        this.images = images;
        this.storage = storage;
        this.access = access;
        this.cleanup = cleanup;
    }

    record Details(GeneratedImageDto image, String model) {}

    Optional<Details> details(String imageId, String tenantId, String userId) {
        return authorized(imageId, tenantId, userId)
                .map(image -> new Details(GeneratedImageDto.from(image), images.model(imageId, tenantId)));
    }

    boolean removed(String imageId, String tenantId, String userId) {
        var thread = images.removedFrom(imageId, tenantId, userId);
        thread.ifPresent(id -> access.require(id, tenantId, userId, java.util.List.of()));
        return thread.isPresent();
    }

    private Optional<GeneratedImage> authorized(String imageId, String tenantId, String userId) {
        return images.findByIdAndTenantId(imageId, tenantId)
                .filter(image -> image.getUserId().equals(userId))
                .filter(image -> {
                    access.require(image.getThreadId(), tenantId, userId, java.util.Collections.singletonList(image.sourceMetadata()));
                    return true;
                });
    }

    Optional<Content> read(String imageId, String tenantId, String userId) {
        return authorized(imageId, tenantId, userId)
                .flatMap(image -> storage.read(image.getStorageReference())
                        .map(bytes -> new Content(bytes, image.getMimeType())));
    }

    GeneratedImageListResponse listByThread(String threadId, String tenantId, String userId, int page, int size) {
        access.require(threadId, tenantId, userId, java.util.List.of());
        var window = PageRequest.of(Math.max(0, page), Math.clamp(size, 1, 100));
        var result = images.findAllByTenantIdAndThreadIdAndUserIdOrderByCreatedAtDesc(
                tenantId, threadId, userId, window);
        if (!result.isEmpty()) access.require(threadId, tenantId, userId,
                result.stream().map(GeneratedImage::sourceMetadata).toList());
        return new GeneratedImageListResponse(result.getContent().stream().map(GeneratedImageDto::from).toList(),
                (int) result.getTotalElements());
    }

    @org.springframework.transaction.annotation.Transactional
    public Deletion delete(String imageId, String tenantId, String userId) {
        var image = images.findByIdAndTenantId(imageId, tenantId).orElse(null);
        if (image == null) return Deletion.MISSING;
        if (!image.getUserId().equals(userId)) return Deletion.FORBIDDEN;

        access.require(image.getThreadId(), tenantId, userId, java.util.Collections.singletonList(image.sourceMetadata()));
        String path = image.getStorageReference();
        images.recordRemoval(imageId, image.getThreadId(), tenantId, userId);
        images.delete(image);
        // Never unlink the raster before the removal marker and metadata deletion commit.
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cleanup.remove(path);
                }
            });
        } else {
            cleanup.remove(path);
        }
        return Deletion.DELETED;
    }

}

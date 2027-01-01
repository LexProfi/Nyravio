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
import ai.evacortex.nyravio.storage.StoragePath;
import ai.evacortex.nyravio.storage.StorageScope;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class ImageStorage {
    private final GeneratedImageRepository images;
    private final JdbcTemplate jdbc;
    private final FileStorageService files;
    private final TransactionTemplate transactions;
    private final ImageAccess access;

    ImageStorage(GeneratedImageRepository images, JdbcTemplate jdbc, FileStorageService files,
                 TransactionTemplate transactions, ImageAccess access) {
        this.images = images;
        this.jdbc = jdbc;
        this.files = files;
        this.transactions = transactions;
        this.access = access;
    }

    ImageGenerationServiceResult save(ImageGenerationServiceRequest request, ImageGenerationResult result,
                                      String dispatch, String size, String quality) {
        var records = new ArrayList<GeneratedImage>();
        var entries = new ArrayList<ImageGenerationResultEntry>();
        var paths = new ArrayList<String>();
        String[] dimensions = size.split("x");
        for (var image : result.images()) {
            String name = "gen-" + UUID.randomUUID() + ("image/png".equals(image.mimeType()) ? ".png" : ".jpg");
            String path = StoragePath.compute(StorageScope.TENANT_SHARED, request.tenantId(), null, name);
            paths.add(path);
            var record = new GeneratedImage(request.tenantId(), request.threadId(), request.userId(),
                    path, request.prompt(), request.policy().defaultProvider());
            record.bind(dispatch, request.sourceMetadata());
            record.setRequestedWidth(Integer.parseInt(dimensions[0]));
            record.setRequestedHeight(Integer.parseInt(dimensions[1]));
            record.setActualWidth(image.width());
            record.setActualHeight(image.height());
            record.setQualityTier(quality);
            record.setMimeType(image.mimeType());
            record.setByteSize((long) image.data().length);
            record.setRevisedPrompt(image.revisedPrompt());
            records.add(record);
            entries.add(new ImageGenerationResultEntry(record.getId(), path, image.mimeType(),
                    image.width(), image.height(), image.data().length, null));
        }
        jdbc.batchUpdate("insert into image_cleanup(path,due_at) values (?,current_timestamp + interval '1' hour)",
                paths, paths.size(), (ps, path) -> ps.setString(1, path));
        try {
            for (int i = 0; i < paths.size(); i++) files.write(paths.get(i), result.images().get(i).data());
            transactions.executeWithoutResult(status -> {
                access.require(request.threadId(), request.tenantId(), request.userId(),
                        java.util.Collections.singletonList(request.sourceMetadata()));
                images.saveAllAndFlush(records);
                for (int i = 0; i < paths.size(); i++) {
                    if (jdbc.update("update image_cleanup set image_id=?,due_at=current_timestamp "
                            + "where path=? and image_id is null and due_at>current_timestamp",
                            records.get(i).getId(), paths.get(i)) != 1)
                        throw new ImageGenerationException("Image staging expired.");
                }
            });
        } catch (RuntimeException failure) {
            // A lost commit acknowledgement must never delete a committed file.
            for (var path : paths) {
                jdbc.update("update image_cleanup set due_at=current_timestamp where path=? and image_id is null", path);
                remove(path);
            }
            throw new ImageGenerationException("Generated images could not be stored.");
        }
        return new ImageGenerationServiceResult(entries, paths.size() < request.count());
    }

    @Scheduled(initialDelay = 60000, fixedDelay = 60000)
    void clean() {
        jdbc.queryForList("select path from image_cleanup where image_id is null and due_at<=current_timestamp order by due_at limit 50",
                String.class).forEach(this::remove);
    }

    void remove(String path) {
        try {
            if (jdbc.update("update image_cleanup set due_at=current_timestamp + interval '5' minute "
                    + "where path=? and image_id is null and due_at<=current_timestamp", path) == 0) return;
            if (files.delete(path) || !files.exists(path)) jdbc.update("delete from image_cleanup where path=? and image_id is null", path);
        } catch (RuntimeException retryLater) {
            org.slf4j.LoggerFactory.getLogger(ImageStorage.class).warn("Image cleanup deferred");
        }
    }
}

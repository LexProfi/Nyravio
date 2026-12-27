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

import ai.evacortex.nyravio.admin.AdminConfigService;
import ai.evacortex.nyravio.llm.ProviderConnection;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.storage.StoragePath;
import ai.evacortex.nyravio.storage.StorageScope;
import ai.evacortex.nyravio.task.BackgroundTaskService;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class ImageGenerationService {

    private static final Logger log =
            LoggerFactory.getLogger(ImageGenerationService.class);

    private final List<ImageGenerationProviderAdapter> adapters;
    private final FileStorageService fileStorageService;
    private final GeneratedImageRepository repository;
    private final ContentSafetyFilter safetyFilter;
    private final ImageRateLimiter rateLimiter;
    private final ImageProviderConnectionResolver connectionResolver;
    private final AdminConfigService adminConfigService;
    private final ObjectMapper objectMapper;
    private final BackgroundTaskService backgroundTaskService;

    public ImageGenerationService(
            List<ImageGenerationProviderAdapter> adapters,
            FileStorageService fileStorageService,
            GeneratedImageRepository repository,
            ContentSafetyFilter safetyFilter,
            ImageRateLimiter rateLimiter,
            ImageProviderConnectionResolver connectionResolver,
            AdminConfigService adminConfigService,
            ObjectMapper objectMapper,
            @Lazy BackgroundTaskService backgroundTaskService) {
        this.adapters = adapters;
        this.fileStorageService = fileStorageService;
        this.repository = repository;
        this.safetyFilter = safetyFilter;
        this.rateLimiter = rateLimiter;
        this.connectionResolver = connectionResolver;
        this.adminConfigService = adminConfigService;
        this.objectMapper = objectMapper;
        this.backgroundTaskService = backgroundTaskService;
    }

    boolean enabled() {
        return ImageGenerationConfig.resolve(adminConfigService, objectMapper).enabled();
    }

    public ImageGenerationServiceResult generateImages(
            ImageGenerationServiceRequest req) {

        ImageGenerationConfig config = ImageGenerationConfig.resolve(
                adminConfigService, objectMapper);

        if (!config.enabled()) {
            throw new ImageGenerationException(
                    "Image generation is not enabled for this tenant");
        }

        if (req.prompt() == null || req.prompt().isBlank()) {
            throw new ImageGenerationException(
                    "Image generation prompt must not be empty");
        }

        if (req.threadId() == null || req.threadId().isBlank()) {
            throw new ImageGenerationException(
                    "Image generation requires a thread context");
        }

        int count = Math.max(1, Math.min(
                req.count(), config.maxImagesPerRequest()));

        String size = req.size() != null ? req.size() : config.defaultSize();
        if (!config.allowedSizes().contains(size)) {
            size = config.defaultSize();
        }

        String quality = req.quality() != null
                ? req.quality() : config.defaultQuality();
        String style = req.style() != null
                ? req.style() : config.defaultStyle();

        ContentSafetyFilter.FilterResult safetyResult =
                safetyFilter.checkPrompt(req.prompt(), config);
        if (!safetyResult.allowed()) {
            throw new ImageGenerationException(safetyResult.reason());
        }

        String effectivePrompt = req.prompt();
        try {
            String enhanced = backgroundTaskService.generateImagePrompt(
                    req.prompt(), req.tenantId(), req.userId(), null, req.threadId());
            if (enhanced != null && !enhanced.isBlank()) {
                effectivePrompt = enhanced;
            }
        } catch (Exception e) {
            log.warn("Image prompt enhancement failed, using original: {}",
                    e.getMessage());
        }

        if (!effectivePrompt.equals(req.prompt())) {
            ContentSafetyFilter.FilterResult enhancedSafetyResult =
                    safetyFilter.checkPrompt(effectivePrompt, config);
            if (!enhancedSafetyResult.allowed()) {
                log.warn(
                        "Enhanced prompt rejected by safety filter, "
                                + "falling back to original");
                effectivePrompt = req.prompt();
            }
        }

        rateLimiter.checkTenantQuota(req.tenantId(), count, config);
        rateLimiter.checkUserRate(
                req.tenantId(), req.userId(), count, config);

        ImageGenerationProviderAdapter adapter =
                resolveAdapter(config.defaultProvider());
        if (adapter == null) {
            throw new ImageGenerationException(
                    "No image generation provider is available");
        }

        ProviderConnection connection = connectionResolver
                .resolve(config.defaultProvider())
                .orElseThrow(() -> new ImageGenerationException(
                        "No provider connection available for image "
                                + "generation"));

        if (Boolean.TRUE.equals(connection.managedCredential())) {
            throw new ImageGenerationException("Image generation needs a separate connection without managed chat credentials");
        }
        String modelId = req.modelId() != null
                ? req.modelId() : "dall-e-3";

        ImageGenerationRequest providerRequest = new ImageGenerationRequest(
                effectivePrompt, size, quality, style, count, modelId, config.callTimeoutSeconds());

        ImageGenerationResult result =
                adapter.generate(providerRequest, connection);

        List<String> writtenPaths = new ArrayList<>();
        List<String> savedEntityIds = new ArrayList<>();
        List<ImageGenerationResultEntry> entries = new ArrayList<>();
        int[] dims = parseDimensions(size);

        try {
            for (GeneratedImageData imageData : result.images()) {
                String filename = "gen-" + UUID.randomUUID()
                        + extensionFor(imageData.mimeType());
                String storagePath = StoragePath.compute(
                        StorageScope.TENANT_SHARED,
                        req.tenantId(), null, filename);

                fileStorageService.write(storagePath, imageData.data());
                writtenPaths.add(storagePath);

                GeneratedImage entity = new GeneratedImage(
                        req.tenantId(), req.threadId(), req.userId(),
                        storagePath, effectivePrompt,
                        config.defaultProvider());

                String revisedPrompt = imageData.revisedPrompt();
                if (revisedPrompt == null
                        && !effectivePrompt.equals(req.prompt())) {
                    revisedPrompt = effectivePrompt;
                }
                entity.setRevisedPrompt(revisedPrompt);
                entity.setRequestedWidth(dims[0]);
                entity.setRequestedHeight(dims[1]);
                entity.setActualWidth(imageData.width());
                entity.setActualHeight(imageData.height());
                entity.setQualityTier(quality);
                entity.setStyleHint(style);
                entity.setMimeType(imageData.mimeType());
                entity.setByteSize((long) imageData.data().length);

                repository.save(entity);
                savedEntityIds.add(entity.getId());

                entries.add(new ImageGenerationResultEntry(
                        entity.getId(), storagePath,
                        imageData.mimeType(),
                        imageData.width(), imageData.height(),
                        imageData.data().length,
                        revisedPrompt));
            }
        } catch (Exception e) {
            cleanupOrphanedRecords(savedEntityIds);
            cleanupOrphanedFiles(writtenPaths);
            if (e instanceof ImageGenerationException ige) {
                throw ige;
            }
            throw new ImageGenerationException(
                    "Failed to store generated images", e);
        }

        log.info("Generated {} image(s) for tenant={}, user={}, thread={}",
                entries.size(), req.tenantId(), req.userId(), req.threadId());

        return new ImageGenerationServiceResult(entries);
    }

    private void cleanupOrphanedRecords(List<String> entityIds) {
        if (entityIds.isEmpty()) {
            return;
        }
        try {
            repository.deleteAllById(entityIds);
        } catch (Exception cleanup) {
            log.warn("Failed to clean up {} orphaned DB records",
                    entityIds.size(), cleanup);
        }
    }

    private void cleanupOrphanedFiles(List<String> paths) {
        for (String path : paths) {
            try {
                fileStorageService.delete(path);
            } catch (Exception cleanup) {
                log.warn("Failed to clean up orphaned file: {}", path,
                        cleanup);
            }
        }
    }

    private ImageGenerationProviderAdapter resolveAdapter(
            String providerName) {
        for (ImageGenerationProviderAdapter adapter : adapters) {
            if (adapter.providerName().equals(providerName)) {
                return adapter;
            }
        }
        return null;
    }

    private static int[] parseDimensions(String size) {
        if (size != null && size.contains("x")) {
            String[] parts = size.split("x", 2);
            try {
                return new int[]{
                        Integer.parseInt(parts[0]),
                        Integer.parseInt(parts[1])
                };
            } catch (NumberFormatException ignored) {
                // fall through
            }
        }
        return new int[]{1024, 1024};
    }

    private static String extensionFor(String mimeType) {
        if (mimeType == null) {
            return ".png";
        }
        return switch (mimeType) {
            case "image/jpeg" -> ".jpg";
            case "image/webp" -> ".webp";
            default -> ".png";
        };
    }
}

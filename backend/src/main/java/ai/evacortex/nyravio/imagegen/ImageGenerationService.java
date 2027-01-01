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
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

@Service
public class ImageGenerationService {
    private final ImageGenerationProviderAdapter adapter;
    private final ImageStorage storage;
    private final ImageAccess access;
    private final ContentSafetyFilter safety;
    private final ImageRateLimiter limits;
    private final ImageProviderConnectionResolver resolver;
    private final AdminConfigService admin;
    private final ObjectMapper mapper;
    private final Semaphore capacity = new Semaphore(2);

    ImageGenerationService(ImageGenerationProviderAdapter adapter, ImageStorage storage, ImageAccess access,
            ContentSafetyFilter safety, ImageRateLimiter limits, ImageProviderConnectionResolver resolver,
            AdminConfigService admin, ObjectMapper mapper) {
        this.adapter = adapter;
        this.storage = storage;
        this.access = access;
        this.safety = safety;
        this.limits = limits;
        this.resolver = resolver;
        this.admin = admin;
        this.mapper = mapper;
    }

    ImageGenerationConfig current() {
        return ImageGenerationConfig.resolve(admin, mapper);
    }

    boolean available(ImageGenerationConfig config) {
        return config.enabled() && config.valid() && resolver.resolve(config).isPresent();
    }

    public ImageGenerationServiceResult generateImages(ImageGenerationServiceRequest req) {
        var config = req.policy();
        if (config == null || !config.enabled() || !config.valid() || !config.equals(current()))
            throw new ImageGenerationException("Image generation settings changed or unavailable.");
        if (req.prompt() == null || req.prompt().isBlank() || req.prompt().length() > 32000
                || req.threadId() == null || req.threadId().isBlank())
            throw new ImageGenerationException("An image prompt and conversation are required.");
        var size = req.size() == null ? config.defaultSize() : req.size();
        var quality = req.quality() == null ? config.defaultQuality() : req.quality();
        if (req.count() < 1 || req.count() > config.maxImagesPerRequest() || !config.allowedSizes().contains(size)
                || !config.qualities().contains(quality) || req.style() != null || req.modelId() != null)
            throw new ImageGenerationException("Invalid image options.");
        var check = safety.checkPrompt(req.prompt(), config);
        if (!check.allowed()) throw new ImageGenerationException(check.reason());
        if (!capacity.tryAcquire()) throw new ImageGenerationException("Image generation is busy.");
        try {
            var target = requireCurrent(req);
            var request = new ImageGenerationRequest(req.prompt(), size, quality, null, req.count(), config.modelId(),
                    config.callTimeoutSeconds(), config.outputFormat(), req.control());
            String id = limits.reserve(req.tenantId(), req.userId(), req.count(), config);
            try {
                if (!target.equals(requireCurrent(req))) throw new ImageGenerationException("Image connection changed.");
            } catch (RuntimeException blocked) {
                limits.released(req.tenantId(), id);
                throw blocked;
            }
            ImageGenerationResult result;
            try {
                result = adapter.generate(request, target);
            } catch (ImageGenerationException failure) {
                if (failure.rejected()) limits.released(req.tenantId(), id);
                throw failure;
            }
            if (result.images().isEmpty() || result.returnedCount() > req.count()
                    || result.images().size() > result.returnedCount()) throw RasterValidation.invalid();
            limits.received(req.tenantId(), id, result);
            return storage.save(req, result, id, size, quality);
        } finally {
            capacity.release();
        }
    }

    private ProviderConnection requireCurrent(ImageGenerationServiceRequest req) {
        access.require(req.threadId(), req.tenantId(), req.userId(), Collections.singletonList(req.sourceMetadata()));
        if (!req.policy().equals(current()) || req.control() != null && !req.control().isActive())
            throw new ImageGenerationException("Image request cancelled or configuration changed.");
        return resolver.resolve(req.policy()).orElseThrow(() -> new ImageGenerationException("Image connection unavailable."));
    }
}

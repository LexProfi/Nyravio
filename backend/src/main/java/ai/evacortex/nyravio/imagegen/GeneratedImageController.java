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
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.storage.FileStorageService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/images")
public class GeneratedImageController {

    private static final Logger log =
            LoggerFactory.getLogger(GeneratedImageController.class);

    private static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of("image/png", "image/jpeg", "image/webp");

    private final GeneratedImageRepository repository;
    private final FileStorageService fileStorageService;
    private final ThreadService threadService;

    public GeneratedImageController(
            GeneratedImageRepository repository,
            FileStorageService fileStorageService,
            ThreadService threadService) {
        this.repository = repository;
        this.fileStorageService = fileStorageService;
        this.threadService = threadService;
    }

    @GetMapping("/{imageId}")
    public ResponseEntity<byte[]> getImage(
            @PathVariable String imageId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Optional<GeneratedImage> imageOpt =
                repository.findByIdAndTenantId(imageId, claims.tenantId());
        if (imageOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        GeneratedImage image = imageOpt.get();
        Optional<byte[]> data =
                fileStorageService.read(image.getStorageReference());
        if (data.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        String contentType = image.getMimeType();
        if (contentType == null
                || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
            contentType = "image/png";
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(contentType));
        headers.setContentLength(data.get().length);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Cache-Control", "private, max-age=3600");

        return new ResponseEntity<>(data.get(), headers, HttpStatus.OK);
    }

    @GetMapping("/thread/{threadId}")
    public ResponseEntity<GeneratedImageListResponse> listByThread(
            @PathVariable String threadId,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        threadService.getThread(
                threadId, claims.tenantId(), claims.subject());

        int safePage = Math.max(0, page);
        int safeSize = Math.max(1, Math.min(size, 100));

        Page<GeneratedImage> result = repository
                .findAllByTenantIdAndThreadIdOrderByCreatedAtDesc(
                        claims.tenantId(), threadId,
                        PageRequest.of(safePage, safeSize));

        List<GeneratedImageDto> dtos = result.getContent().stream()
                .map(GeneratedImageDto::from)
                .toList();

        return ResponseEntity.ok(new GeneratedImageListResponse(
                dtos, (int) result.getTotalElements()));
    }

    @DeleteMapping("/{imageId}")
    public ResponseEntity<Void> deleteImage(
            @PathVariable String imageId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        Optional<GeneratedImage> imageOpt =
                repository.findByIdAndTenantId(imageId, claims.tenantId());
        if (imageOpt.isEmpty()) {
            return ResponseEntity.notFound().build();
        }

        GeneratedImage image = imageOpt.get();
        if (!image.getUserId().equals(claims.subject())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }

        String storagePath = image.getStorageReference();
        repository.delete(image);
        try {
            fileStorageService.delete(storagePath);
        } catch (Exception e) {
            log.warn("Failed to delete storage file after DB removal: {}",
                    storagePath, e);
        }

        return ResponseEntity.noContent().build();
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

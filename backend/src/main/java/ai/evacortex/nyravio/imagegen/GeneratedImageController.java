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

import ai.evacortex.nyravio.identity.TokenClaims;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Set;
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

    private static final Set<String> ALLOWED_CONTENT_TYPES =
            Set.of("image/png", "image/jpeg", "image/webp");

    private final GeneratedImageService images;

    GeneratedImageController(GeneratedImageService images) {
        this.images = images;
    }

    @GetMapping("/{imageId}")
    public ResponseEntity<byte[]> getImage(
            @PathVariable String imageId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        var content = images.read(imageId, claims.tenantId(), claims.subject());
        if (content.isEmpty()) return ResponseEntity.status(images.removed(imageId, claims.tenantId(), claims.subject())
                ? HttpStatus.GONE : HttpStatus.NOT_FOUND).cacheControl(org.springframework.http.CacheControl.noStore()).build();

        byte[] data = content.get().bytes();
        String contentType = content.get().mimeType();
        if (contentType == null
                || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
            return ResponseEntity.notFound().build();
        }

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(contentType));
        headers.setContentLength(data.length);
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Cache-Control", "private, no-store");

        return new ResponseEntity<>(data, headers, HttpStatus.OK);
    }

    @GetMapping("/{imageId}/details")
    public ResponseEntity<GeneratedImageService.Details> details(@PathVariable String imageId, HttpServletRequest request) {
        var claims = requireClaims(request);
        if (claims == null) return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        return images.details(imageId, claims.tenantId(), claims.subject())
                .map(value -> ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(value))
                .orElseGet(() -> ResponseEntity.notFound().build());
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

        return ResponseEntity.ok(images.listByThread(threadId, claims.tenantId(), claims.subject(), page, size));
    }

    @DeleteMapping("/{imageId}")
    public ResponseEntity<Void> deleteImage(
            @PathVariable String imageId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        if (claims == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }

        return switch (images.delete(imageId, claims.tenantId(), claims.subject())) {
            case MISSING, FORBIDDEN -> ResponseEntity.notFound().build();
            case DELETED -> ResponseEntity.noContent().build();
        };
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        return (TokenClaims) request.getAttribute("tokenClaims");
    }
}

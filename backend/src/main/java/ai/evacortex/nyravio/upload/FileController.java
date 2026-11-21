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
package ai.evacortex.nyravio.upload;

import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.storage.ContentTypeDetector;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import org.springframework.core.io.InputStreamResource;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.InsufficientAuthenticationException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/files")
public class FileController {

    private final FileUploadService fileUploadService;

    public FileController(FileUploadService fileUploadService) {
        this.fileUploadService = fileUploadService;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<FileUploadResponse> upload(
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        FileUploadResponse response = fileUploadService.upload(
                file, claims.tenantId(), claims.subject());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<Page<FileUploadResponse>> listFiles(
            Pageable pageable,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        Page<FileUploadResponse> page = fileUploadService.listFiles(
                claims.tenantId(), claims.subject(), pageable);
        return ResponseEntity.ok(page);
    }

    @GetMapping("/{fileId}")
    public ResponseEntity<FileUploadResponse> getMetadata(
            @PathVariable String fileId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        FileUploadResponse response = fileUploadService.getMetadata(
                fileId, claims.tenantId(), claims.subject());
        return ResponseEntity.ok(response);
    }

    @GetMapping("/{fileId}/content")
    public ResponseEntity<InputStreamResource> getContent(
            @PathVariable String fileId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        FileStreamResult result = fileUploadService.getContentStream(
                fileId, claims.tenantId(), claims.subject());

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(
                ContentTypeDetector.safeDownloadContentType(result.contentType())));
        headers.setContentLength(result.size());
        headers.setContentDisposition(ContentDisposition.attachment()
                .filename(result.filename(), StandardCharsets.UTF_8)
                .build());
        headers.set("X-Content-Type-Options", "nosniff");

        return ResponseEntity.ok().headers(headers)
                .body(new InputStreamResource(result.stream()));
    }

    @DeleteMapping("/{fileId}")
    public ResponseEntity<Void> delete(
            @PathVariable String fileId,
            HttpServletRequest request) {
        TokenClaims claims = requireClaims(request);
        fileUploadService.softDelete(fileId, claims.tenantId(), claims.subject());
        return ResponseEntity.noContent().build();
    }

    private static TokenClaims requireClaims(HttpServletRequest request) {
        TokenClaims claims = (TokenClaims) request.getAttribute("tokenClaims");
        if (claims == null) {
            throw new InsufficientAuthenticationException("Authentication required");
        }
        return claims;
    }
}

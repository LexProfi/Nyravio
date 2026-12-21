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

import ai.evacortex.nyravio.corpus.DocumentDeletionService;

import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import ai.evacortex.nyravio.storage.ContentTypeDetector;
import ai.evacortex.nyravio.storage.FileStorageException;
import ai.evacortex.nyravio.storage.FileSizeLimitExceededException;
import ai.evacortex.nyravio.storage.FileStorageProperties;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.storage.StoragePath;
import ai.evacortex.nyravio.storage.StorageScope;
import java.io.InputStream;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.function.ThrowingSupplier;
import org.springframework.web.multipart.MultipartFile;

@Service
public class FileUploadService {

    static final int MAX_FILENAME_LENGTH = 500;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_PAGE_SIZE = 20;

    private final FileStorageService storageService;
    private final FileUploadRepository repository;
    private final FileStorageProperties storageProperties;
    private final EventPublisher eventPublisher;
    private final DocumentDeletionService documentDeletion;

    public FileUploadService(FileStorageService storageService,
                             FileUploadRepository repository,
                             FileStorageProperties storageProperties,
                             EventPublisher eventPublisher,
                             DocumentDeletionService documentDeletion) {
        this.storageService = storageService;
        this.repository = repository;
        this.storageProperties = storageProperties;
        this.eventPublisher = eventPublisher;
        this.documentDeletion = documentDeletion;
    }

    public FileUploadResponse upload(MultipartFile file, String tenantId, String userId) {
        return uploadFile(new Source(file.getOriginalFilename(), file.getSize(), file::getBytes), tenantId, userId);
    }

    /** Read content only after the caller has checked ownership and size limits. */
    public record Source(String filename, long size, ThrowingSupplier<byte[]> content) {}

    public FileUploadResponse uploadFile(Source file, String tenantId, String userId) {
        long size = file.size();
        if (size > storageProperties.maxFileSizeBytes()) {
            throw new FileSizeLimitExceededException(size, storageProperties.maxFileSizeBytes());
        }

        byte[] data = file.content().get((message, cause) ->
                new FileStorageException("Failed to read uploaded file", cause));

        String originalFilename = sanitizeFilename(file.filename());
        String detectedType = ContentTypeDetector.detect(data, originalFilename);

        String fileId = UUID.randomUUID().toString();
        String extension = extractExtension(originalFilename);
        String storageName = extension.isEmpty() ? fileId : fileId + "." + extension;
        String storagePath = StoragePath.compute(StorageScope.USER_PERSONAL, tenantId, userId, storageName);

        storageService.write(storagePath, data);

        FileUpload entity = new FileUpload(fileId, tenantId, userId, originalFilename,
                storagePath, size, detectedType);
        try {
            repository.saveAndFlush(entity);
        } catch (RuntimeException e) {
            try {
                storageService.delete(storagePath);
            } catch (RuntimeException suppressed) {
                e.addSuppressed(suppressed);
            }
            throw e;
        }

        if (TransactionSynchronizationManager.isActualTransactionActive()
                && TransactionSynchronizationManager.isSynchronizationActive()) {
            // The profile update can still roll back after the upload metadata was flushed.
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status == STATUS_ROLLED_BACK) storageService.delete(storagePath);
                }
            });
        }

        try {
            eventPublisher.publish(tenantId, "upload.completed",
                    Map.of("fileId", entity.getId(),
                            "filename", entity.getOriginalFilename(),
                            "size", entity.getFileSize(),
                            "contentType", entity.getContentType()),
                    EventTarget.forUser(userId));
        } catch (RuntimeException ignored) {
            // event publishing is fire-and-forget — must not fail upload
        }
        return FileUploadResponse.from(entity);
    }

    @Transactional(readOnly = true)
    public FileUploadResponse getMetadata(String fileId, String tenantId, String userId) {
        FileUpload entity = findActiveFile(fileId, tenantId, userId);
        return FileUploadResponse.from(entity);
    }

    @Transactional(readOnly = true)
    public FileContentResult getContent(String fileId, String tenantId, String userId) {
        FileUpload entity = findActiveFile(fileId, tenantId, userId);
        byte[] data = storageService.read(entity.getStoragePath())
                .orElseThrow(() -> new FileNotFoundException(fileId));
        return new FileContentResult(data, entity.getContentType(), entity.getOriginalFilename());
    }

    /**
     * Opens a streaming read handle for a file. The caller is responsible for
     * closing the returned {@link InputStream}. This avoids loading the
     * complete file (up to 100 MB) into heap memory.
     */
    @Transactional(readOnly = true)
    public FileStreamResult getContentStream(String fileId, String tenantId, String userId) {
        FileUpload entity = findActiveFile(fileId, tenantId, userId);
        InputStream stream = storageService.readStream(entity.getStoragePath())
                .orElseThrow(() -> new FileNotFoundException(fileId));
        return new FileStreamResult(stream, entity.getContentType(),
                entity.getOriginalFilename(), entity.getFileSize());
    }

    @Transactional
    public void softDelete(String fileId, String tenantId, String userId) {
        FileUpload entity = repository.findByIdAndTenantIdForUpdate(fileId, tenantId)
                .filter(file -> file.getStatus() == FileUploadStatus.READY
                        && file.getOwnerId().equals(userId))
                .orElseThrow(() -> new FileNotFoundException(fileId));
        documentDeletion.deleteLockedFile(entity);
    }

    @Transactional(readOnly = true)
    public Page<FileUploadResponse> listFiles(String tenantId, String userId, Pageable pageable) {
        Pageable capped = capPageSize(pageable);
        return repository.findAllByTenantIdAndOwnerIdAndStatusOrderByCreatedAtDesc(
                tenantId, userId, FileUploadStatus.READY, capped)
                .map(FileUploadResponse::from);
    }

    private static Pageable capPageSize(Pageable pageable) {
        if (pageable.isUnpaged()) {
            return org.springframework.data.domain.PageRequest.of(0, DEFAULT_PAGE_SIZE);
        }
        int size = Math.min(pageable.getPageSize(), MAX_PAGE_SIZE);
        if (size == pageable.getPageSize()) {
            return pageable;
        }
        return org.springframework.data.domain.PageRequest.of(
                pageable.getPageNumber(), size, pageable.getSort());
    }

    private FileUpload findActiveFile(String fileId, String tenantId, String userId) {
        return repository.findByIdAndTenantIdAndOwnerIdAndStatus(
                fileId, tenantId, userId, FileUploadStatus.READY)
                .orElseThrow(() -> new FileNotFoundException(fileId));
    }

    static String sanitizeFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "unnamed";
        }
        int lastSep = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        if (lastSep >= 0) {
            filename = filename.substring(lastSep + 1);
        }
        filename = filename.replaceAll("[\\x00-\\x1f\\x7f]", "");
        if (filename.isBlank() || filename.equals(".") || filename.equals("..")) {
            return "unnamed";
        }
        if (filename.length() <= MAX_FILENAME_LENGTH) {
            return filename;
        }
        String extension = extractExtension(filename);
        int dotAndExt = extension.isEmpty() ? 0 : extension.length() + 1;
        if (dotAndExt >= MAX_FILENAME_LENGTH) {
            return filename.substring(0, MAX_FILENAME_LENGTH);
        }
        return filename.substring(0, MAX_FILENAME_LENGTH - dotAndExt) + "." + extension;
    }

    private static String extractExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == filename.length() - 1) {
            return "";
        }
        return filename.substring(dotIndex + 1).toLowerCase(Locale.ROOT);
    }
}

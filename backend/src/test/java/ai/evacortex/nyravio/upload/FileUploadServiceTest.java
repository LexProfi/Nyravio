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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.event.EventPublisher;
import ai.evacortex.nyravio.event.EventTarget;
import ai.evacortex.nyravio.storage.FileStorageException;
import ai.evacortex.nyravio.storage.FileStorageProperties;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.storage.FileSizeLimitExceededException;
import ai.evacortex.nyravio.storage.WriteResult;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.multipart.MultipartFile;

@ExtendWith(MockitoExtension.class)
class FileUploadServiceTest {

    private static final String TENANT = "test-tenant";
    private static final String USER_ID = "user-1";
    private static final long MAX_SIZE = 104_857_600L;

    @Mock private FileStorageService storageService;
    @Mock private FileUploadRepository repository;
    @Mock private EventPublisher eventPublisher;
    @Mock private MultipartFile multipartFile;

    private FileUploadService service;

    @BeforeEach
    void setUp() {
        FileStorageProperties properties = new FileStorageProperties("/tmp/test", MAX_SIZE, "local");
        service = new FileUploadService(storageService, repository, properties, eventPublisher);
    }

    @Test
    void uploadSuccessReturnResponse() throws IOException {
        byte[] data = "hello world".getBytes();
        when(multipartFile.getSize()).thenReturn((long) data.length);
        when(multipartFile.getBytes()).thenReturn(data);
        when(multipartFile.getOriginalFilename()).thenReturn("test.txt");
        when(storageService.write(anyString(), any(byte[].class)))
                .thenReturn(new WriteResult(data.length, "text/plain"));
        when(repository.saveAndFlush(any(FileUpload.class))).thenAnswer(inv -> inv.getArgument(0));

        FileUploadResponse response = service.upload(multipartFile, TENANT, USER_ID);

        assertThat(response.id()).isNotBlank();
        assertThat(response.originalFilename()).isEqualTo("test.txt");
        assertThat(response.fileSize()).isEqualTo(data.length);
        assertThat(response.contentType()).isEqualTo("text/plain");
        assertThat(response.status()).isEqualTo("READY");
        assertThat(response.createdAt()).isNotNull();

        verify(storageService).write(anyString(), eq(data));

        ArgumentCaptor<FileUpload> captor = ArgumentCaptor.forClass(FileUpload.class);
        verify(repository).saveAndFlush(captor.capture());
        FileUpload saved = captor.getValue();
        assertThat(saved.getTenantId()).isEqualTo(TENANT);
        assertThat(saved.getOwnerId()).isEqualTo(USER_ID);
        assertThat(saved.getStoragePath()).contains("tenant/" + TENANT + "/users/" + USER_ID);
    }

    @Test
    void uploadExceedsSizeLimitThrows() {
        when(multipartFile.getSize()).thenReturn(MAX_SIZE + 1);

        assertThatThrownBy(() -> service.upload(multipartFile, TENANT, USER_ID))
                .isInstanceOf(FileSizeLimitExceededException.class);

        verify(storageService, never()).write(anyString(), any());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void uploadEmptyFileSucceeds() throws IOException {
        byte[] data = new byte[0];
        when(multipartFile.getSize()).thenReturn(0L);
        when(multipartFile.getBytes()).thenReturn(data);
        when(multipartFile.getOriginalFilename()).thenReturn("empty.txt");
        when(storageService.write(anyString(), any(byte[].class)))
                .thenReturn(new WriteResult(0, "application/octet-stream"));
        when(repository.saveAndFlush(any(FileUpload.class))).thenAnswer(inv -> inv.getArgument(0));

        FileUploadResponse response = service.upload(multipartFile, TENANT, USER_ID);

        assertThat(response.fileSize()).isEqualTo(0);
    }

    @Test
    void uploadDetectsContentTypeFromMagicBytes() throws IOException {
        byte[] pngHeader = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        when(multipartFile.getSize()).thenReturn((long) pngHeader.length);
        when(multipartFile.getBytes()).thenReturn(pngHeader);
        when(multipartFile.getOriginalFilename()).thenReturn("image.png");
        when(storageService.write(anyString(), any(byte[].class)))
                .thenReturn(new WriteResult(pngHeader.length, "application/octet-stream"));
        when(repository.saveAndFlush(any(FileUpload.class))).thenAnswer(inv -> inv.getArgument(0));

        FileUploadResponse response = service.upload(multipartFile, TENANT, USER_ID);

        assertThat(response.contentType()).isEqualTo("image/png");
    }

    @Test
    void uploadNullFilenameUsesDefault() throws IOException {
        byte[] data = "content".getBytes();
        when(multipartFile.getSize()).thenReturn((long) data.length);
        when(multipartFile.getBytes()).thenReturn(data);
        when(multipartFile.getOriginalFilename()).thenReturn(null);
        when(storageService.write(anyString(), any(byte[].class)))
                .thenReturn(new WriteResult(data.length, "application/octet-stream"));
        when(repository.saveAndFlush(any(FileUpload.class))).thenAnswer(inv -> inv.getArgument(0));

        FileUploadResponse response = service.upload(multipartFile, TENANT, USER_ID);

        assertThat(response.originalFilename()).isEqualTo("unnamed");
    }

    @Test
    void uploadStorageWriteFailurePropagates() throws IOException {
        byte[] data = "fail".getBytes();
        when(multipartFile.getSize()).thenReturn((long) data.length);
        when(multipartFile.getBytes()).thenReturn(data);
        when(multipartFile.getOriginalFilename()).thenReturn("fail.txt");
        when(storageService.write(anyString(), any(byte[].class)))
                .thenThrow(new FileStorageException("disk full", new IOException()));

        assertThatThrownBy(() -> service.upload(multipartFile, TENANT, USER_ID))
                .isInstanceOf(FileStorageException.class)
                .hasMessageContaining("disk full");

        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void getMetadataReturnsResponse() {
        FileUpload entity = new FileUpload("file-1", TENANT, USER_ID, "doc.pdf",
                "tenant/t/users/u/abc.pdf", 1024, "application/pdf");
        when(repository.findByIdAndTenantIdAndOwnerIdAndStatus(
                entity.getId(), TENANT, USER_ID, FileUploadStatus.READY))
                .thenReturn(Optional.of(entity));

        FileUploadResponse response = service.getMetadata(entity.getId(), TENANT, USER_ID);

        assertThat(response.id()).isEqualTo(entity.getId());
        assertThat(response.originalFilename()).isEqualTo("doc.pdf");
        assertThat(response.contentType()).isEqualTo("application/pdf");
    }

    @Test
    void getMetadataNotFoundThrows() {
        when(repository.findByIdAndTenantIdAndOwnerIdAndStatus(
                "missing", TENANT, USER_ID, FileUploadStatus.READY))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getMetadata("missing", TENANT, USER_ID))
                .isInstanceOf(FileNotFoundException.class);
    }

    @Test
    void getMetadataWrongTenantThrows() {
        when(repository.findByIdAndTenantIdAndOwnerIdAndStatus(
                "file-1", "other-tenant", USER_ID, FileUploadStatus.READY))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getMetadata("file-1", "other-tenant", USER_ID))
                .isInstanceOf(FileNotFoundException.class);
    }

    @Test
    void getContentReturnsBytesAndMetadata() {
        FileUpload entity = new FileUpload("file-2", TENANT, USER_ID, "data.csv",
                "tenant/t/users/u/abc.csv", 50, "text/csv");
        byte[] content = "a,b,c".getBytes();
        when(repository.findByIdAndTenantIdAndOwnerIdAndStatus(
                entity.getId(), TENANT, USER_ID, FileUploadStatus.READY))
                .thenReturn(Optional.of(entity));
        when(storageService.read(entity.getStoragePath())).thenReturn(Optional.of(content));

        FileContentResult result = service.getContent(entity.getId(), TENANT, USER_ID);

        assertThat(result.data()).isEqualTo(content);
        assertThat(result.contentType()).isEqualTo("text/csv");
        assertThat(result.filename()).isEqualTo("data.csv");
    }

    @Test
    void getContentStorageMissingThrows() {
        FileUpload entity = new FileUpload("file-3", TENANT, USER_ID, "gone.txt",
                "tenant/t/users/u/abc.txt", 10, "text/plain");
        when(repository.findByIdAndTenantIdAndOwnerIdAndStatus(
                entity.getId(), TENANT, USER_ID, FileUploadStatus.READY))
                .thenReturn(Optional.of(entity));
        when(storageService.read(entity.getStoragePath())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getContent(entity.getId(), TENANT, USER_ID))
                .isInstanceOf(FileNotFoundException.class);
    }

    @Test
    void softDeleteMarksEntityDeleted() {
        FileUpload entity = new FileUpload("file-4", TENANT, USER_ID, "old.txt",
                "tenant/t/users/u/abc.txt", 100, "text/plain");
        when(repository.findByIdAndTenantIdAndOwnerIdAndStatus(
                entity.getId(), TENANT, USER_ID, FileUploadStatus.READY))
                .thenReturn(Optional.of(entity));
        when(repository.save(any(FileUpload.class))).thenAnswer(inv -> inv.getArgument(0));

        service.softDelete(entity.getId(), TENANT, USER_ID);

        assertThat(entity.getStatus()).isEqualTo(FileUploadStatus.DELETED);
        assertThat(entity.getDeletedAt()).isNotNull();
        verify(repository).save(entity);
    }

    @Test
    void uploadDbFailureDeletesStorageFile() throws IOException {
        byte[] data = "orphan".getBytes();
        when(multipartFile.getSize()).thenReturn((long) data.length);
        when(multipartFile.getBytes()).thenReturn(data);
        when(multipartFile.getOriginalFilename()).thenReturn("orphan.txt");
        when(storageService.write(anyString(), any(byte[].class)))
                .thenReturn(new WriteResult(data.length, "text/plain"));
        when(repository.saveAndFlush(any(FileUpload.class)))
                .thenThrow(new RuntimeException("DB constraint violation"));

        assertThatThrownBy(() -> service.upload(multipartFile, TENANT, USER_ID))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("DB constraint violation");

        verify(storageService).delete(anyString());
    }

    @Test
    void uploadReadBytesFailureThrowsStorageException() throws IOException {
        when(multipartFile.getSize()).thenReturn(10L);
        when(multipartFile.getBytes()).thenThrow(new IOException("stream closed"));

        assertThatThrownBy(() -> service.upload(multipartFile, TENANT, USER_ID))
                .isInstanceOf(FileStorageException.class)
                .hasMessageContaining("Failed to read uploaded file");

        verify(storageService, never()).write(anyString(), any());
        verify(repository, never()).saveAndFlush(any());
    }

    @Test
    void sanitizeFilenameStripsPathSeparators() {
        assertThat(FileUploadService.sanitizeFilename("C:\\Users\\foo\\doc.txt"))
                .isEqualTo("doc.txt");
        assertThat(FileUploadService.sanitizeFilename("/home/user/report.pdf"))
                .isEqualTo("report.pdf");
        assertThat(FileUploadService.sanitizeFilename("nested/path/file.txt"))
                .isEqualTo("file.txt");
    }

    @Test
    void sanitizeFilenamePathSeparatorOnlyReturnsUnnamed() {
        assertThat(FileUploadService.sanitizeFilename("/")).isEqualTo("unnamed");
        assertThat(FileUploadService.sanitizeFilename("\\")).isEqualTo("unnamed");
        assertThat(FileUploadService.sanitizeFilename("/   ")).isEqualTo("unnamed");
    }

    @Test
    void sanitizeFilenameDotOnlyReturnsUnnamed() {
        assertThat(FileUploadService.sanitizeFilename(".")).isEqualTo("unnamed");
        assertThat(FileUploadService.sanitizeFilename("..")).isEqualTo("unnamed");
    }

    @Test
    void sanitizeFilenameStripsControlCharacters() {
        assertThat(FileUploadService.sanitizeFilename("evil\u0000.txt")).isEqualTo("evil.txt");
        assertThat(FileUploadService.sanitizeFilename("tab\there.txt")).isEqualTo("tabhere.txt");
    }

    @Test
    void sanitizeFilenameTruncatesPreservingExtension() {
        String longName = "a".repeat(498) + ".txt";
        String result = FileUploadService.sanitizeFilename(longName);

        assertThat(result.length()).isEqualTo(FileUploadService.MAX_FILENAME_LENGTH);
        assertThat(result).endsWith(".txt");
    }

    @Test
    void sanitizeFilenameTruncatesWhenExtensionExceedsLimit() {
        String longExt = "a." + "x".repeat(FileUploadService.MAX_FILENAME_LENGTH);
        String result = FileUploadService.sanitizeFilename(longExt);

        assertThat(result.length()).isEqualTo(FileUploadService.MAX_FILENAME_LENGTH);
    }

    @Test
    void sanitizeFilenameWithinLimitPassesThrough() {
        assertThat(FileUploadService.sanitizeFilename("normal.txt")).isEqualTo("normal.txt");
    }

    @Test
    void uploadPublishesEventOnSuccess() throws IOException {
        byte[] data = "hello".getBytes();
        when(multipartFile.getSize()).thenReturn((long) data.length);
        when(multipartFile.getBytes()).thenReturn(data);
        when(multipartFile.getOriginalFilename()).thenReturn("test.txt");
        when(storageService.write(anyString(), any(byte[].class)))
                .thenReturn(new WriteResult(data.length, "text/plain"));
        when(repository.saveAndFlush(any(FileUpload.class))).thenAnswer(inv -> inv.getArgument(0));

        FileUploadResponse response = service.upload(multipartFile, TENANT, USER_ID);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<Map<String, Object>> payloadCaptor =
                ArgumentCaptor.forClass(Map.class);
        verify(eventPublisher).publish(
                eq(TENANT), eq("upload.completed"),
                payloadCaptor.capture(),
                eq(EventTarget.forUser(USER_ID)));

        Map<String, Object> payload = payloadCaptor.getValue();
        assertThat(payload.get("fileId")).isEqualTo(response.id());
        assertThat(payload.get("filename")).isEqualTo("test.txt");
        assertThat(payload.get("size")).isEqualTo((long) data.length);
        assertThat(payload.get("contentType")).isEqualTo("text/plain");
    }

    @Test
    void uploadDoesNotPublishEventOnSizeExceeded() {
        when(multipartFile.getSize()).thenReturn(MAX_SIZE + 1);

        try {
            service.upload(multipartFile, TENANT, USER_ID);
        } catch (FileSizeLimitExceededException ignored) {
        }

        verify(eventPublisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    void uploadDoesNotPublishEventOnDbFailure() throws IOException {
        byte[] data = "fail".getBytes();
        when(multipartFile.getSize()).thenReturn((long) data.length);
        when(multipartFile.getBytes()).thenReturn(data);
        when(multipartFile.getOriginalFilename()).thenReturn("fail.txt");
        when(storageService.write(anyString(), any(byte[].class)))
                .thenReturn(new WriteResult(data.length, "text/plain"));
        when(repository.saveAndFlush(any(FileUpload.class)))
                .thenThrow(new RuntimeException("DB error"));

        try {
            service.upload(multipartFile, TENANT, USER_ID);
        } catch (RuntimeException ignored) {
        }

        verify(eventPublisher, never()).publish(any(), any(), any(), any());
    }

    @Test
    void listFilesReturnsPaginatedActiveFiles() {
        FileUpload f1 = new FileUpload("f1", TENANT, USER_ID, "a.txt", "p1", 10, "text/plain");
        FileUpload f2 = new FileUpload("f2", TENANT, USER_ID, "b.txt", "p2", 20, "text/plain");
        Page<FileUpload> page = new PageImpl<>(List.of(f1, f2), PageRequest.of(0, 10), 2);
        when(repository.findAllByTenantIdAndOwnerIdAndStatusOrderByCreatedAtDesc(
                TENANT, USER_ID, FileUploadStatus.READY, PageRequest.of(0, 10)))
                .thenReturn(page);

        Page<FileUploadResponse> result = service.listFiles(TENANT, USER_ID, PageRequest.of(0, 10));

        assertThat(result.getTotalElements()).isEqualTo(2);
        assertThat(result.getContent()).hasSize(2);
        assertThat(result.getContent().get(0).originalFilename()).isEqualTo("a.txt");
    }
}

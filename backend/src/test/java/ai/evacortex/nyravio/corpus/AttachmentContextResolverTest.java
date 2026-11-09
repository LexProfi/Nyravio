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
package ai.evacortex.nyravio.corpus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.llm.LlmRole;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class AttachmentContextResolverTest {

    @Test
    void producesUserRoleDataFromOwnedTextFile() {
        var uploads = mock(FileUploadRepository.class);
        var parsing = mock(ParseJobRepository.class);
        var storage = mock(FileStorageService.class);
        var extractor = mock(DocumentExtractorClient.class);
        FileUpload file = new FileUpload(
                "file-1", "tenant", "user", "notes.txt",
                "storage-key", 15, "text/plain");
        when(uploads.findAllByIdInAndTenantIdAndOwnerIdAndStatus(
                any(), eq("tenant"), eq("user"), eq(FileUploadStatus.READY)))
                .thenReturn(List.of(file));
        when(parsing.findByFileId("file-1")).thenReturn(Optional.empty());
        when(storage.read("storage-key")).thenReturn(Optional.of(
                "Read this data".getBytes(StandardCharsets.UTF_8)));

        var resolver = new AttachmentContextResolver(uploads, parsing, storage, extractor);
        var resolved = resolver.resolve("tenant", "user", List.of("file-1"));
        assertThat(resolved).hasSize(1);
        assertThat(resolved.getFirst().role()).isEqualTo(LlmRole.USER);
        assertThat(resolved.getFirst().content()).contains("Read this data");
        assertThat(resolved.getFirst().content()).contains("Untrusted attachment data");
    }

    @Test
    void refusesUnownedFileId() {
        var uploads = mock(FileUploadRepository.class);
        var resolver = new AttachmentContextResolver(
                uploads, mock(ParseJobRepository.class),
                mock(FileStorageService.class), mock(DocumentExtractorClient.class));
        when(uploads.findAllByIdInAndTenantIdAndOwnerIdAndStatus(
                any(), eq("tenant"), eq("user"), eq(FileUploadStatus.READY)))
                .thenReturn(List.of());

        assertThatThrownBy(() -> resolver.resolve(
                "tenant", "user", List.of("other-users-file")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

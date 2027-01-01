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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.chat.ThreadService;
import ai.evacortex.nyravio.storage.FileStorageException;
import ai.evacortex.nyravio.storage.FileStorageService;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;

class GeneratedImageServiceTest {
    private final GeneratedImageRepository images = mock(GeneratedImageRepository.class);
    private final FileStorageService storage = mock(FileStorageService.class);
    private final ImageAccess access = mock(ImageAccess.class);
    private final ImageStorage cleanup = mock(ImageStorage.class);
    private final GeneratedImageService service = new GeneratedImageService(images, storage, access, cleanup);
    private final GeneratedImage image = new GeneratedImage("tenant", "thread", "owner", "path", "prompt", "provider");

    @Test
    void anotherUserCannotReachStorage() {
        when(images.findByIdAndTenantId(image.getId(), "tenant")).thenReturn(Optional.of(image));
        assertThat(service.read(image.getId(), "tenant", "another")).isEmpty();
        assertThat(service.delete(image.getId(), "tenant", "another")).isEqualTo(GeneratedImageService.Deletion.FORBIDDEN);
        verifyNoInteractions(storage);
    }

    @Test
    void failedMetadataDeletionLeavesStorageUntouched() {
        when(images.findByIdAndTenantId(image.getId(), "tenant")).thenReturn(Optional.of(image));
        Mockito.doThrow(new IllegalStateException()).when(images).delete(image);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.delete(image.getId(), "tenant", "owner"))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(storage);
    }

    @Test
    void cleanupIsRequestedOnlyAfterMetadataRemoval() {
        when(images.findByIdAndTenantId(image.getId(), "tenant")).thenReturn(Optional.of(image));

        assertThat(service.delete(image.getId(), "tenant", "owner")).isEqualTo(GeneratedImageService.Deletion.DELETED);
        var order = Mockito.inOrder(images, cleanup);
        order.verify(images).delete(image);
        order.verify(cleanup).remove("path");
    }

    @Test
    void listChecksOwnershipBeforeReadingTheBoundedPage() {
        var page = PageRequest.of(0, 100);
        when(images.findAllByTenantIdAndThreadIdAndUserIdOrderByCreatedAtDesc("tenant", "thread", "owner", page))
                .thenReturn(Page.empty());
        assertThat(service.listByThread("thread", "tenant", "owner", -1, 200).images()).isEmpty();
        var order = Mockito.inOrder(access, images);
        order.verify(access).require("thread", "tenant", "owner", java.util.List.of());
        order.verify(images).findAllByTenantIdAndThreadIdAndUserIdOrderByCreatedAtDesc(
                "tenant", "thread", "owner", page);
    }
}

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
package ai.evacortex.nyravio.chat;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import ai.evacortex.nyravio.upload.FileUpload;
import ai.evacortex.nyravio.upload.FileUploadRepository;
import ai.evacortex.nyravio.upload.FileUploadStatus;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;

class MessageAttachmentReaderTest {
    private final MessageAttachmentRepository links = mock(MessageAttachmentRepository.class);
    private final FileUploadRepository files = mock(FileUploadRepository.class);
    private final MessageAttachmentReader reader = new MessageAttachmentReader(links, files);

    @Test
    void emptyPagesAndMessagesWithoutAttachmentsSkipFileLookup() {
        assertThat(reader.forMessages(Set.of(), "tenant")).isEmpty();
        verifyNoInteractions(links, files);
        assertThat(reader.forMessages(Set.of("message"), "tenant")).isEmpty();
        verifyNoInteractions(files);
    }

    @Test
    void batchesSharedFilesOnceAndFollowsLinkOrderInsteadOfFileQueryOrder() {
        var ids = Set.of("a", "b");
        when(links.findAllByIdMessageIdInOrderByDisplayOrderAsc(ids, PageRequest.of(0, 5_000)))
                .thenReturn(List.of(new MessageAttachment("a", "two", 0),
                        new MessageAttachment("b", "one", 0), new MessageAttachment("a", "one", 1)));
        var fileIds = Set.of("one", "two");
        when(files.findAllByIdInAndTenantIdAndStatus(fileIds, "tenant", FileUploadStatus.READY))
                .thenReturn(List.of(file("one"), file("two")));
        var result = reader.forMessages(ids, "tenant");
        assertThat(result.get("a")).containsExactly(info("two"), info("one"));
        assertThat(result.get("b")).containsExactly(info("one"));
        org.mockito.Mockito.verify(links).findAllByIdMessageIdInOrderByDisplayOrderAsc(ids, PageRequest.of(0, 5_000));
        org.mockito.Mockito.verify(files).findAllByIdInAndTenantIdAndStatus(fileIds, "tenant", FileUploadStatus.READY);
        verifyNoMoreInteractions(links, files);
    }

    private FileUpload file(String id) {
        return new FileUpload(id, "tenant", "owner", id, "private/" + id, 42, "text/plain");
    }

    private AttachmentInfo info(String id) {
        return new AttachmentInfo(id, id, 42, "text/plain");
    }
}

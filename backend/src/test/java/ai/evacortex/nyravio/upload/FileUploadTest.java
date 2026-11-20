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

import ai.evacortex.nyravio.corpus.FileIngestionStatus;
import org.junit.jupiter.api.Test;

class FileUploadTest {

    private FileUpload upload() {
        return new FileUpload("f1", "t1", "o1", "test.txt", "/tmp/test.txt", 100, "text/plain");
    }

    @Test
    void advanceForward_uploadsToProcessing() {
        FileUpload f = upload();
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.UPLOADED);
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.PROCESSING);
    }

    @Test
    void advanceForward_processingToIndexed() {
        FileUpload f = upload();
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        f.advanceIngestionStatus(FileIngestionStatus.INDEXED);
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.INDEXED);
    }

    @Test
    void advanceForward_processingToPartiallyIndexed() {
        FileUpload f = upload();
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        f.advanceIngestionStatus(FileIngestionStatus.PARTIALLY_INDEXED);
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.PARTIALLY_INDEXED);
    }

    @Test
    void advanceBlocked_indexedCannotRegress() {
        FileUpload f = upload();
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        f.advanceIngestionStatus(FileIngestionStatus.INDEXED);
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.INDEXED);
    }

    @Test
    void advanceBlocked_failedCannotRegress() {
        FileUpload f = upload();
        f.markIngestionFailed();
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.FAILED);
    }

    @Test
    void advanceBlocked_partiallyIndexedCannotRegressToProcessing() {
        FileUpload f = upload();
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        f.advanceIngestionStatus(FileIngestionStatus.PARTIALLY_INDEXED);
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.PARTIALLY_INDEXED);
    }

    @Test
    void markIngestionFailed_overridesAnyState() {
        FileUpload f = upload();
        f.advanceIngestionStatus(FileIngestionStatus.PROCESSING);
        f.markIngestionFailed();
        assertThat(f.getIngestionStatus()).isEqualTo(FileIngestionStatus.FAILED);
    }
}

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
package ai.evacortex.nyravio.storage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FileStoragePropertiesTest {

    @Test
    void defaultsAppliedForNullValues() {
        FileStorageProperties props = new FileStorageProperties(null, 0, null);
        assertThat(props.baseDirectory()).isEqualTo(FileStorageProperties.DEFAULT_BASE_DIRECTORY);
        assertThat(props.maxFileSizeBytes()).isEqualTo(FileStorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES);
        assertThat(props.backend()).isEqualTo(FileStorageProperties.DEFAULT_BACKEND);
    }

    @Test
    void defaultsAppliedForBlankValues() {
        FileStorageProperties props = new FileStorageProperties("  ", -1, " ");
        assertThat(props.baseDirectory()).isEqualTo(FileStorageProperties.DEFAULT_BASE_DIRECTORY);
        assertThat(props.maxFileSizeBytes()).isEqualTo(FileStorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES);
        assertThat(props.backend()).isEqualTo(FileStorageProperties.DEFAULT_BACKEND);
    }

    @Test
    void validValuesPreserved() {
        FileStorageProperties props = new FileStorageProperties("/data/files", 50_000_000L, "s3");
        assertThat(props.baseDirectory()).isEqualTo("/data/files");
        assertThat(props.maxFileSizeBytes()).isEqualTo(50_000_000L);
        assertThat(props.backend()).isEqualTo("s3");
    }

    @Test
    void defaultMaxFileSizeIs100MB() {
        assertThat(FileStorageProperties.DEFAULT_MAX_FILE_SIZE_BYTES).isEqualTo(104_857_600L);
    }

    @Test
    void defaultBaseDirectoryIsAppDataUploads() {
        assertThat(FileStorageProperties.DEFAULT_BASE_DIRECTORY).isEqualTo("/app/data/uploads");
    }
}

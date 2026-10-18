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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.storage")
public record FileStorageProperties(
        String baseDirectory,
        long maxFileSizeBytes,
        String backend
) {

    static final String DEFAULT_BASE_DIRECTORY = "/app/data/uploads";
    static final long DEFAULT_MAX_FILE_SIZE_BYTES = 104_857_600L;
    static final String DEFAULT_BACKEND = "local";

    public FileStorageProperties {
        if (baseDirectory == null || baseDirectory.isBlank()) {
            baseDirectory = DEFAULT_BASE_DIRECTORY;
        }
        if (maxFileSizeBytes <= 0) {
            maxFileSizeBytes = DEFAULT_MAX_FILE_SIZE_BYTES;
        }
        if (backend == null || backend.isBlank()) {
            backend = DEFAULT_BACKEND;
        }
    }
}

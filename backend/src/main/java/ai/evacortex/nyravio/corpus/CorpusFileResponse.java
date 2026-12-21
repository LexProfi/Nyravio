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

import ai.evacortex.nyravio.upload.FileIngestionStatus;
import ai.evacortex.nyravio.upload.FileUpload;
import java.time.Instant;

public record CorpusFileResponse(
        String id,
        String originalFilename,
        long fileSize,
        String contentType,
        FileIngestionStatus ingestionStatus,
        Instant createdAt
) {

    public static CorpusFileResponse from(FileUpload file) {
        return new CorpusFileResponse(
                file.getId(),
                file.getOriginalFilename(),
                file.getFileSize(),
                file.getContentType(),
                file.getIngestionStatus(),
                file.getCreatedAt()
        );
    }
}

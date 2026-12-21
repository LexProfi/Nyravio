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

public record FileIngestionStatusResponse(
        String fileId,
        String originalFilename,
        FileIngestionStatus ingestionStatus,
        JobStatus parseStatus,
        String parseError,
        JobStatus ingestStatus,
        String ingestError
) {

    public static FileIngestionStatusResponse from(FileUpload file, ParseJob parseJob,
                                                    IngestJob ingestJob) {
        return new FileIngestionStatusResponse(
                file.getId(),
                file.getOriginalFilename(),
                file.getIngestionStatus(),
                parseJob != null ? parseJob.getStatus() : null,
                parseJob != null ? parseJob.getErrorMessage() : null,
                ingestJob != null ? ingestJob.getStatus() : null,
                ingestJob != null ? ingestJob.getErrorMessage() : null
        );
    }
}

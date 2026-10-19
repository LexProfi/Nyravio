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

import java.time.Instant;

public record FileUploadResponse(
        String id,
        String originalFilename,
        long fileSize,
        String contentType,
        String status,
        Instant createdAt
) {

    public static FileUploadResponse from(FileUpload entity) {
        return new FileUploadResponse(
                entity.getId(),
                entity.getOriginalFilename(),
                entity.getFileSize(),
                entity.getContentType(),
                entity.getStatus().name(),
                entity.getCreatedAt());
    }
}

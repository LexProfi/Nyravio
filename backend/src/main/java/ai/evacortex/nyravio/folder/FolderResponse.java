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
package ai.evacortex.nyravio.folder;

import java.time.Instant;

public record FolderResponse(
        String id,
        String name,
        String parentFolderId,
        int position,
        boolean expanded,
        String items,
        String data,
        String meta,
        Instant createdAt,
        Instant updatedAt) {

    public static FolderResponse from(Folder folder) {
        return new FolderResponse(
                folder.getId(),
                folder.getName(),
                folder.getParentFolderId(),
                folder.getPosition(),
                folder.isExpanded(),
                folder.getItems(),
                folder.getData(),
                folder.getMeta(),
                folder.getCreatedAt(),
                folder.getUpdatedAt());
    }
}

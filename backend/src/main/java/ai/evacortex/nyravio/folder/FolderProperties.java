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

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "nyravio.folder")
public record FolderProperties(
        int maxDepth,
        int maxFoldersPerUser,
        int maxItemsPerFolder
) {

    static final int DEFAULT_MAX_DEPTH = 5;
    static final int DEFAULT_MAX_FOLDERS = 200;
    static final int DEFAULT_MAX_ITEMS = 500;

    public FolderProperties {
        if (maxDepth <= 0) {
            maxDepth = DEFAULT_MAX_DEPTH;
        }
        if (maxFoldersPerUser <= 0) {
            maxFoldersPerUser = DEFAULT_MAX_FOLDERS;
        }
        if (maxItemsPerFolder <= 0) {
            maxItemsPerFolder = DEFAULT_MAX_ITEMS;
        }
    }
}

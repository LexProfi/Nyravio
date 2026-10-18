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

import java.nio.file.Path;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class StoragePath {

    private static final Logger log = LoggerFactory.getLogger(StoragePath.class);

    private StoragePath() {
    }

    public static String compute(StorageScope scope, String tenantId, String ownerId, String filename) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("tenantId must not be blank");
        }
        if (filename == null || filename.isBlank()) {
            throw new IllegalArgumentException("filename must not be blank");
        }

        String safeTenant = sanitizeSegment(tenantId);
        String safeFilename = sanitizeSegment(filename);

        return switch (scope) {
            case TENANT_SHARED -> "tenant/" + safeTenant + "/shared/" + safeFilename;
            case USER_PERSONAL -> {
                if (ownerId == null || ownerId.isBlank()) {
                    throw new IllegalArgumentException("ownerId must not be blank for USER_PERSONAL scope");
                }
                yield "tenant/" + safeTenant + "/users/" + sanitizeSegment(ownerId) + "/" + safeFilename;
            }
            case PROJECT_PRIVATE -> {
                if (ownerId == null || ownerId.isBlank()) {
                    throw new IllegalArgumentException("ownerId must not be blank for PROJECT_PRIVATE scope");
                }
                yield "tenant/" + safeTenant + "/projects/" + sanitizeSegment(ownerId) + "/" + safeFilename;
            }
        };
    }

    public static String sanitize(String path) {
        if (path == null) {
            return "";
        }
        String result = path;
        while (result.contains("//")) {
            result = result.replace("//", "/");
        }
        if (result.startsWith("/")) {
            result = result.substring(1);
        }
        return result;
    }

    public static Path resolve(Path baseDir, String logicalPath) {
        String safe = (logicalPath == null) ? "" : logicalPath;
        Path resolved = baseDir.resolve(safe).normalize();
        Path normalizedBase = baseDir.normalize();
        if (!resolved.startsWith(normalizedBase)) {
            log.warn("Path traversal attempt blocked: {}", safe);
            throw new PathTraversalException();
        }
        return resolved;
    }

    static String extractFilename(String logicalPath) {
        if (logicalPath == null || logicalPath.isBlank()) {
            return logicalPath;
        }
        int lastSlash = logicalPath.lastIndexOf('/');
        if (lastSlash < 0) {
            return logicalPath;
        }
        return logicalPath.substring(lastSlash + 1);
    }

    private static String sanitizeSegment(String segment) {
        String cleaned = segment.replace("/", "").replace("\\", "");
        if (cleaned.isEmpty() || ".".equals(cleaned) || "..".equals(cleaned)) {
            throw new IllegalArgumentException("Invalid path segment: " + segment);
        }
        return cleaned;
    }
}

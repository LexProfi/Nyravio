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

import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class ContentTypeDetector {

    static final String DEFAULT_CONTENT_TYPE = "application/octet-stream";

    private static final String MIME_ZIP = "application/zip";

    // Content types that can execute scripts when rendered inline by browsers
    private static final Set<String> UNSAFE_DOWNLOAD_TYPES = Set.of(
            "image/svg+xml", "text/html", "application/xhtml+xml",
            "text/xml", "application/xml"
    );

    private static final Map<String, String> EXTENSION_MAP = Map.ofEntries(
            Map.entry(".pdf", "application/pdf"),
            Map.entry(".png", "image/png"),
            Map.entry(".jpg", "image/jpeg"),
            Map.entry(".jpeg", "image/jpeg"),
            Map.entry(".gif", "image/gif"),
            Map.entry(".svg", "image/svg+xml"),
            Map.entry(".webp", "image/webp"),
            Map.entry(".txt", "text/plain"),
            Map.entry(".csv", "text/csv"),
            Map.entry(".json", "application/json"),
            Map.entry(".xml", "application/xml"),
            Map.entry(".html", "text/html"),
            Map.entry(".htm", "text/html"),
            Map.entry(".md", "text/markdown"),
            Map.entry(".zip", "application/zip"),
            Map.entry(".docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
            Map.entry(".xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
            Map.entry(".pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation")
    );

    private ContentTypeDetector() {
    }

    public static String detect(byte[] data, String filename) {
        String fromMagic = detectFromMagicBytes(data);
        if (fromMagic != null) {
            if (MIME_ZIP.equals(fromMagic)) {
                String fromExtension = detectFromExtension(filename);
                if (fromExtension != null && !MIME_ZIP.equals(fromExtension)) {
                    return fromExtension;
                }
            }
            return fromMagic;
        }
        String fromExtension = detectFromExtension(filename);
        if (fromExtension != null) {
            return fromExtension;
        }
        return DEFAULT_CONTENT_TYPE;
    }

    static String detectFromMagicBytes(byte[] data) {
        if (data == null || data.length < 4) {
            return null;
        }
        if (data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F') {
            return "application/pdf";
        }
        if (data[0] == (byte) 0x89 && data[1] == 'P' && data[2] == 'N' && data[3] == 'G') {
            return "image/png";
        }
        if (data[0] == (byte) 0xFF && data[1] == (byte) 0xD8 && data[2] == (byte) 0xFF) {
            return "image/jpeg";
        }
        if (data[0] == 'G' && data[1] == 'I' && data[2] == 'F' && data[3] == '8') {
            return "image/gif";
        }
        if (data[0] == 'P' && data[1] == 'K' && data[2] == 0x03 && data[3] == 0x04) {
            return "application/zip";
        }
        if (data[0] == (byte) 0x52 && data[1] == (byte) 0x49
                && data[2] == (byte) 0x46 && data[3] == (byte) 0x46
                && data.length >= 12
                && data[8] == (byte) 0x57 && data[9] == (byte) 0x45
                && data[10] == (byte) 0x42 && data[11] == (byte) 0x50) {
            return "image/webp";
        }
        return null;
    }

    /**
     * Returns a safe content type for use in HTTP download responses.
     * Types capable of executing scripts (SVG, HTML, XML) are replaced
     * with {@code application/octet-stream} to prevent stored XSS.
     */
    public static String safeDownloadContentType(String contentType) {
        if (contentType == null) {
            return DEFAULT_CONTENT_TYPE;
        }
        String lower = contentType.toLowerCase(Locale.ROOT).split(";")[0].strip();
        if (UNSAFE_DOWNLOAD_TYPES.contains(lower)) {
            return DEFAULT_CONTENT_TYPE;
        }
        return contentType;
    }

    static String detectFromExtension(String filename) {
        if (filename == null || filename.isBlank()) {
            return null;
        }
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex < 0 || dotIndex == filename.length() - 1) {
            return null;
        }
        String extension = filename.substring(dotIndex).toLowerCase(Locale.ROOT);
        return EXTENSION_MAP.get(extension);
    }
}

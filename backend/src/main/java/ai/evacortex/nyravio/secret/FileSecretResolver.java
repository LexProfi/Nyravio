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
package ai.evacortex.nyravio.secret;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

/**
 * Resolves secrets from local files.
 * Reference format: {@code file:/absolute/path/to/secret}
 * Only absolute paths are accepted. Symlinks are resolved to the real target.
 */
@Component
public class FileSecretResolver implements SecretResolver {

    @Override
    public String scheme() {
        return "file";
    }

    @Override
    public String resolve(String payload) {
        if (payload == null || payload.isBlank()) {
            throw new SecretResolutionException("file: path is empty");
        }

        Path path = Path.of(payload);
        if (!path.isAbsolute()) {
            throw new SecretResolutionException("file: path must be absolute: " + payload);
        }

        Path resolved;
        try {
            resolved = path.toRealPath();
        } catch (NoSuchFileException e) {
            throw new SecretResolutionException("file: not found: " + payload);
        } catch (IOException e) {
            throw new SecretResolutionException("file: unable to resolve path: " + payload, e);
        }

        if (!Files.isRegularFile(resolved)) {
            throw new SecretResolutionException("file: not a regular file: " + payload);
        }
        if (!Files.isReadable(resolved)) {
            throw new SecretResolutionException("file: not readable: " + payload);
        }

        try {
            String value = Files.readString(resolved).stripTrailing();
            if (value.isEmpty()) {
                throw new SecretResolutionException("file: resolved value is empty: " + payload);
            }
            return value;
        } catch (IOException e) {
            throw new SecretResolutionException("file: read failed: " + payload, e);
        }
    }
}

/*
 * Copyright 2026 Aleksandr Listopad
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.secret;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import org.springframework.stereotype.Component;

/**
 * Resolves secrets from local files.
 * Reference format: {@code file:/absolute/path/to/secret}
 * Only absolute paths are accepted. One level of symlink is followed.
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

        // Follow one symlink level, then verify the target is a regular file
        Path resolved;
        try {
            resolved = Files.exists(path, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(path)
                    ? Files.readSymbolicLink(path)
                    : path;
        } catch (IOException e) {
            throw new SecretResolutionException("file: unable to resolve symlink: " + payload, e);
        }

        if (!Files.exists(resolved)) {
            throw new SecretResolutionException("file: not found: " + payload);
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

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

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class LocalFileStorageService implements FileStorageService {

    private static final Logger log = LoggerFactory.getLogger(LocalFileStorageService.class);

    private final Path baseDirectory;
    private final long maxFileSizeBytes;

    public LocalFileStorageService(FileStorageProperties properties) {
        this.baseDirectory = Path.of(properties.baseDirectory());
        this.maxFileSizeBytes = properties.maxFileSizeBytes();
    }

    @PostConstruct
    void init() {
        if (!Files.exists(baseDirectory)) {
            throw new IllegalStateException(
                    "Storage base directory does not exist: " + baseDirectory);
        }
        if (!Files.isDirectory(baseDirectory)) {
            throw new IllegalStateException(
                    "Storage base directory is not a directory: " + baseDirectory);
        }
        log.info("Local file storage initialized: baseDirectory={}, maxFileSizeBytes={}",
                baseDirectory, maxFileSizeBytes);
    }

    @Override
    public WriteResult write(String logicalPath, byte[] data) {
        if (data.length > maxFileSizeBytes) {
            throw new FileSizeLimitExceededException(data.length, maxFileSizeBytes);
        }

        Path target = StoragePath.resolve(baseDirectory, logicalPath);
        String filename = StoragePath.extractFilename(logicalPath);
        String contentType = ContentTypeDetector.detect(data, filename);

        try {
            Files.createDirectories(target.getParent());
            Path tempFile = Files.createTempFile(target.getParent(), ".nyravio-", ".tmp");
            try {
                try (OutputStream out = Files.newOutputStream(tempFile)) {
                    out.write(data);
                }
                try {
                    Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING,
                            StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tempFile, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException e) {
                try {
                    Files.deleteIfExists(tempFile);
                } catch (IOException suppressed) {
                    e.addSuppressed(suppressed);
                }
                throw e;
            }
        } catch (IOException e) {
            log.error("Failed to write file: {}", logicalPath, e);
            throw new FileStorageException("File storage write failed", e);
        }

        return new WriteResult(data.length, contentType);
    }

    @Override
    public Optional<byte[]> read(String logicalPath) {
        Path target = StoragePath.resolve(baseDirectory, logicalPath);
        try {
            return Optional.of(Files.readAllBytes(target));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            log.error("Failed to read file: {}", logicalPath, e);
            throw new FileStorageException("File storage read failed", e);
        }
    }

    @Override
    public Optional<InputStream> readStream(String logicalPath) {
        Path target = StoragePath.resolve(baseDirectory, logicalPath);
        try {
            return Optional.of(Files.newInputStream(target));
        } catch (NoSuchFileException e) {
            return Optional.empty();
        } catch (IOException e) {
            log.error("Failed to open stream for file: {}", logicalPath, e);
            throw new FileStorageException("File storage read failed", e);
        }
    }

    @Override
    public boolean delete(String logicalPath) {
        Path target = StoragePath.resolve(baseDirectory, logicalPath);
        try {
            return Files.deleteIfExists(target);
        } catch (IOException e) {
            log.warn("Failed to delete file: {}", logicalPath, e);
            return false;
        }
    }

    @Override
    public boolean exists(String logicalPath) {
        Path target = StoragePath.resolve(baseDirectory, logicalPath);
        return Files.exists(target);
    }
}

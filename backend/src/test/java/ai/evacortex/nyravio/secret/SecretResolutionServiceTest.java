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

import static org.assertj.core.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SecretResolutionServiceTest {

    private SecretResolutionService service;
    private SecretResolutionService serviceWithPlainBlocked;

    @BeforeEach
    void setUp() {
        List<SecretResolver> resolvers = List.of(
                new EnvSecretResolver(),
                new FileSecretResolver(),
                new PlainSecretResolver());
        service = new SecretResolutionService(resolvers, new SecretProperties(true));
        serviceWithPlainBlocked = new SecretResolutionService(resolvers, new SecretProperties(false));
    }

    @Test
    void plainSchemeReturnsLiteralValue() {
        assertThat(service.resolve("plain:my-secret")).isEqualTo("my-secret");
    }

    @Test
    void plainSchemeBlockedWhenNotAllowed() {
        assertThatThrownBy(() -> serviceWithPlainBlocked.resolve("plain:my-secret"))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("blocked");
    }

    @Test
    void envSchemeResolvesFromEnvironment() {
        // PATH is universally available on Linux/Mac
        String resolved = service.resolve("env:PATH");
        assertThat(resolved).isNotBlank();
    }

    @Test
    void envSchemeFailsForUnsetVariable() {
        assertThatThrownBy(() -> service.resolve("env:NYRAVIO_NONEXISTENT_VAR_12345"))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("not set");
    }

    @Test
    void fileSchemeResolvesFromFile(@TempDir Path tempDir) throws IOException {
        Path secretFile = tempDir.resolve("secret.txt");
        Files.writeString(secretFile, "file-secret-value\n");

        String resolved = service.resolve("file:" + secretFile.toAbsolutePath());
        assertThat(resolved).isEqualTo("file-secret-value");
    }

    @Test
    void fileSchemeTrimsTrailingWhitespace(@TempDir Path tempDir) throws IOException {
        Path secretFile = tempDir.resolve("secret.txt");
        Files.writeString(secretFile, "value  \n\n");

        assertThat(service.resolve("file:" + secretFile.toAbsolutePath())).isEqualTo("value");
    }

    @Test
    void fileSchemeFailsForMissingFile() {
        assertThatThrownBy(() -> service.resolve("file:/nonexistent/path/secret"))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("not found");
    }

    @Test
    void fileSchemeRejectsRelativePath() {
        assertThatThrownBy(() -> service.resolve("file:relative/path"))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("absolute");
    }

    @Test
    void fileSchemeFailsForEmptyFile(@TempDir Path tempDir) throws IOException {
        Path emptyFile = tempDir.resolve("empty.txt");
        Files.writeString(emptyFile, "");

        assertThatThrownBy(() -> service.resolve("file:" + emptyFile.toAbsolutePath()))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("empty");
    }

    @Test
    void fileSchemeRejectsDirectory(@TempDir Path tempDir) {
        assertThatThrownBy(() -> service.resolve("file:" + tempDir.toAbsolutePath()))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("not a regular file");
    }

    @Test
    void unknownSchemeThrows() {
        assertThatThrownBy(() -> service.resolve("vault:secret/data"))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("Unknown secret scheme");
    }

    @Test
    void malformedReferenceThrows() {
        assertThatThrownBy(() -> service.resolve("no-colon"))
                .isInstanceOf(SecretResolutionException.class)
                .hasMessageContaining("Malformed");
    }

    @Test
    void nullReferenceThrows() {
        assertThatThrownBy(() -> service.resolve(null))
                .isInstanceOf(SecretResolutionException.class);
    }

    @Test
    void blankReferenceThrows() {
        assertThatThrownBy(() -> service.resolve("   "))
                .isInstanceOf(SecretResolutionException.class);
    }

    @Test
    void plainSchemeWithEmptyValueThrows() {
        assertThatThrownBy(() -> service.resolve("plain:"))
                .isInstanceOf(SecretResolutionException.class);
    }
}

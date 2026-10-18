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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LocalFileStorageServiceTest {

    @TempDir
    Path tempDir;

    private LocalFileStorageService service;

    @BeforeEach
    void setUp() {
        FileStorageProperties props = new FileStorageProperties(
                tempDir.toString(), 1_048_576L, "local");
        service = new LocalFileStorageService(props);
        service.init();
    }

    @Nested
    class Init {

        @Test
        void failsWhenBaseDirectoryDoesNotExist() {
            FileStorageProperties props = new FileStorageProperties(
                    "/nonexistent/path/that/does/not/exist", 1_048_576L, "local");
            LocalFileStorageService svc = new LocalFileStorageService(props);
            assertThatThrownBy(svc::init)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("does not exist");
        }

        @Test
        void failsWhenBaseDirectoryIsFile(@TempDir Path dir) throws IOException {
            Path file = dir.resolve("not-a-dir.txt");
            Files.writeString(file, "content");
            FileStorageProperties props = new FileStorageProperties(
                    file.toString(), 1_048_576L, "local");
            LocalFileStorageService svc = new LocalFileStorageService(props);
            assertThatThrownBy(svc::init)
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("not a directory");
        }

        @Test
        void succeedsForValidDirectory() {
            FileStorageProperties props = new FileStorageProperties(
                    tempDir.toString(), 1_048_576L, "local");
            LocalFileStorageService svc = new LocalFileStorageService(props);
            svc.init();
        }
    }

    @Nested
    class Write {

        @Test
        void writesFileAndReturnsBytesWritten() {
            byte[] data = "hello world".getBytes(StandardCharsets.UTF_8);
            WriteResult result = service.write("tenant/t1/shared/test.txt", data);
            assertThat(result.bytesWritten()).isEqualTo(data.length);
            assertThat(result.contentType()).isNotNull();
        }

        @Test
        void createsParentDirectories() {
            byte[] data = "data".getBytes(StandardCharsets.UTF_8);
            service.write("tenant/t1/users/u1/deep/nested/file.txt", data);
            Path expected = tempDir.resolve("tenant/t1/users/u1/deep/nested/file.txt");
            assertThat(expected).exists();
        }

        @Test
        void replacesExistingFile() {
            byte[] first = "first".getBytes(StandardCharsets.UTF_8);
            byte[] second = "second content".getBytes(StandardCharsets.UTF_8);
            service.write("tenant/t1/shared/f.txt", first);
            WriteResult result = service.write("tenant/t1/shared/f.txt", second);
            assertThat(result.bytesWritten()).isEqualTo(second.length);
            Optional<byte[]> read = service.read("tenant/t1/shared/f.txt");
            assertThat(read).isPresent();
            assertThat(new String(read.get(), StandardCharsets.UTF_8)).isEqualTo("second content");
        }

        @Test
        void rejectsOversizedFile() {
            byte[] data = new byte[1_048_577];
            assertThatThrownBy(() -> service.write("tenant/t1/shared/big.bin", data))
                    .isInstanceOf(FileSizeLimitExceededException.class);
        }

        @Test
        void acceptsFileAtExactLimit() {
            byte[] data = new byte[1_048_576];
            WriteResult result = service.write("tenant/t1/shared/exact.bin", data);
            assertThat(result.bytesWritten()).isEqualTo(1_048_576);
        }

        @Test
        void detectsContentTypeFromMagicBytes() {
            byte[] pngData = new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
            WriteResult result = service.write("tenant/t1/shared/image.dat", pngData);
            assertThat(result.contentType()).isEqualTo("image/png");
        }

        @Test
        void detectsContentTypeFromExtension() {
            byte[] data = "random data".getBytes(StandardCharsets.UTF_8);
            WriteResult result = service.write("tenant/t1/shared/file.json", data);
            assertThat(result.contentType()).isEqualTo("application/json");
        }

        @Test
        void returnsDefaultContentTypeForUnknown() {
            byte[] data = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05};
            WriteResult result = service.write("tenant/t1/shared/file.xyz", data);
            assertThat(result.contentType()).isEqualTo(ContentTypeDetector.DEFAULT_CONTENT_TYPE);
        }

        @Test
        void rejectsTraversalPath() {
            byte[] data = "data".getBytes(StandardCharsets.UTF_8);
            assertThatThrownBy(() -> service.write("../../etc/passwd", data))
                    .isInstanceOf(PathTraversalException.class);
        }

        @Test
        void writesEmptyFile() {
            WriteResult result = service.write("tenant/t1/shared/empty.txt", new byte[0]);
            assertThat(result.bytesWritten()).isZero();
        }

        @Test
        void writesPdfWithCorrectDetection() {
            byte[] pdfData = new byte[]{'%', 'P', 'D', 'F', '-', '1', '.', '7'};
            WriteResult result = service.write("tenant/t1/shared/doc.pdf", pdfData);
            assertThat(result.contentType()).isEqualTo("application/pdf");
        }

        @Test
        void fileContentMatchesInput() throws IOException {
            byte[] data = "precise content check".getBytes(StandardCharsets.UTF_8);
            service.write("tenant/t1/shared/verify.txt", data);
            Path file = tempDir.resolve("tenant/t1/shared/verify.txt");
            assertThat(Files.readAllBytes(file)).isEqualTo(data);
        }
    }

    @Nested
    class Read {

        @Test
        void readsExistingFile() {
            byte[] data = "read me".getBytes(StandardCharsets.UTF_8);
            service.write("tenant/t1/shared/readable.txt", data);
            Optional<byte[]> result = service.read("tenant/t1/shared/readable.txt");
            assertThat(result).isPresent();
            assertThat(new String(result.get(), StandardCharsets.UTF_8)).isEqualTo("read me");
        }

        @Test
        void returnsEmptyForMissingFile() {
            Optional<byte[]> result = service.read("tenant/t1/shared/nonexistent.txt");
            assertThat(result).isEmpty();
        }

        @Test
        void rejectsTraversalPath() {
            assertThatThrownBy(() -> service.read("../../etc/passwd"))
                    .isInstanceOf(PathTraversalException.class);
        }

        @Test
        void readsEmptyFile() {
            service.write("tenant/t1/shared/empty.bin", new byte[0]);
            Optional<byte[]> result = service.read("tenant/t1/shared/empty.bin");
            assertThat(result).isPresent();
            assertThat(result.get()).isEmpty();
        }

        @Test
        void readsBinaryData() {
            byte[] binary = new byte[256];
            for (int i = 0; i < 256; i++) {
                binary[i] = (byte) i;
            }
            service.write("tenant/t1/shared/binary.dat", binary);
            Optional<byte[]> result = service.read("tenant/t1/shared/binary.dat");
            assertThat(result).isPresent();
            assertThat(result.get()).isEqualTo(binary);
        }
    }

    @Nested
    class Delete {

        @Test
        void deletesExistingFile() {
            service.write("tenant/t1/shared/doomed.txt", "bye".getBytes(StandardCharsets.UTF_8));
            boolean result = service.delete("tenant/t1/shared/doomed.txt");
            assertThat(result).isTrue();
            assertThat(service.exists("tenant/t1/shared/doomed.txt")).isFalse();
        }

        @Test
        void returnsFalseForMissingFile() {
            boolean result = service.delete("tenant/t1/shared/ghost.txt");
            assertThat(result).isFalse();
        }

        @Test
        void rejectsTraversalPath() {
            assertThatThrownBy(() -> service.delete("../../etc/passwd"))
                    .isInstanceOf(PathTraversalException.class);
        }

        @Test
        void deleteIsIdempotent() {
            service.write("tenant/t1/shared/once.txt", "data".getBytes(StandardCharsets.UTF_8));
            service.delete("tenant/t1/shared/once.txt");
            boolean secondDelete = service.delete("tenant/t1/shared/once.txt");
            assertThat(secondDelete).isFalse();
        }
    }

    @Nested
    class Exists {

        @Test
        void returnsTrueForExistingFile() {
            service.write("tenant/t1/shared/here.txt", "present".getBytes(StandardCharsets.UTF_8));
            assertThat(service.exists("tenant/t1/shared/here.txt")).isTrue();
        }

        @Test
        void returnsFalseForMissingFile() {
            assertThat(service.exists("tenant/t1/shared/missing.txt")).isFalse();
        }

        @Test
        void rejectsTraversalPath() {
            assertThatThrownBy(() -> service.exists("../../etc/passwd"))
                    .isInstanceOf(PathTraversalException.class);
        }

        @Test
        void returnsFalseAfterDelete() {
            service.write("tenant/t1/shared/temp.txt", "tmp".getBytes(StandardCharsets.UTF_8));
            service.delete("tenant/t1/shared/temp.txt");
            assertThat(service.exists("tenant/t1/shared/temp.txt")).isFalse();
        }
    }

    @Nested
    class Isolation {

        @Test
        void differentTenantsCannotAccessEachOthersFiles() {
            service.write("tenant/t1/shared/secret.txt", "t1 data".getBytes(StandardCharsets.UTF_8));
            Optional<byte[]> result = service.read("tenant/t2/shared/secret.txt");
            assertThat(result).isEmpty();
        }

        @Test
        void differentUsersHaveIsolatedPaths() {
            service.write("tenant/t1/users/u1/file.txt", "u1 data".getBytes(StandardCharsets.UTF_8));
            service.write("tenant/t1/users/u2/file.txt", "u2 data".getBytes(StandardCharsets.UTF_8));
            Optional<byte[]> u1 = service.read("tenant/t1/users/u1/file.txt");
            Optional<byte[]> u2 = service.read("tenant/t1/users/u2/file.txt");
            assertThat(u1).isPresent();
            assertThat(u2).isPresent();
            assertThat(new String(u1.get(), StandardCharsets.UTF_8)).isEqualTo("u1 data");
            assertThat(new String(u2.get(), StandardCharsets.UTF_8)).isEqualTo("u2 data");
        }

        @Test
        void projectScopeIsIsolated() {
            service.write("tenant/t1/projects/p1/data.csv", "p1".getBytes(StandardCharsets.UTF_8));
            assertThat(service.exists("tenant/t1/projects/p2/data.csv")).isFalse();
        }
    }
}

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

import java.nio.file.Path;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StoragePathTest {

    @Nested
    class Compute {

        @Test
        void tenantSharedPath() {
            String result = StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "report.pdf");
            assertThat(result).isEqualTo("tenant/t1/shared/report.pdf");
        }

        @Test
        void userPersonalPath() {
            String result = StoragePath.compute(StorageScope.USER_PERSONAL, "t1", "user-1", "notes.txt");
            assertThat(result).isEqualTo("tenant/t1/users/user-1/notes.txt");
        }

        @Test
        void projectPrivatePath() {
            String result = StoragePath.compute(StorageScope.PROJECT_PRIVATE, "t1", "proj-1", "data.csv");
            assertThat(result).isEqualTo("tenant/t1/projects/proj-1/data.csv");
        }

        @Test
        void rejectsNullTenantId() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, null, null, "f.txt"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void rejectsBlankTenantId() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, "  ", null, "f.txt"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("tenantId");
        }

        @Test
        void rejectsNullFilename() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, null))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("filename");
        }

        @Test
        void rejectsBlankFilename() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "  "))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("filename");
        }

        @Test
        void rejectsNullOwnerIdForUserPersonal() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.USER_PERSONAL, "t1", null, "f.txt"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ownerId");
        }

        @Test
        void rejectsBlankOwnerIdForUserPersonal() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.USER_PERSONAL, "t1", " ", "f.txt"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ownerId");
        }

        @Test
        void rejectsNullOwnerIdForProjectPrivate() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.PROJECT_PRIVATE, "t1", null, "f.txt"))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining("ownerId");
        }

        @Test
        void rejectsDotDotTenantId() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, "..", null, "f.txt"))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejectsDotDotFilename() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, ".."))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejectsDotFilename() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "."))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void stripsSlashFromFilename() {
            String result = StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "sub/file.txt");
            assertThat(result).isEqualTo("tenant/t1/shared/subfile.txt");
        }

        @Test
        void stripsBackslashFromSegments() {
            String result = StoragePath.compute(StorageScope.USER_PERSONAL, "t1", "u\\1", "f.txt");
            assertThat(result).isEqualTo("tenant/t1/users/u1/f.txt");
        }

        @Test
        void tenantSharedAcceptsNullOwnerId() {
            String result = StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "f.txt");
            assertThat(result).isEqualTo("tenant/t1/shared/f.txt");
        }

        @Test
        void handlesFilenameWithSpaces() {
            String result = StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "my file.pdf");
            assertThat(result).isEqualTo("tenant/t1/shared/my file.pdf");
        }

        @Test
        void handlesUnicodeFilename() {
            String result = StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "\u0444\u0430\u0439\u043B.txt");
            assertThat(result).isEqualTo("tenant/t1/shared/\u0444\u0430\u0439\u043B.txt");
        }

        @Test
        void handlesFilenameWithMultipleDots() {
            String result = StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "archive.tar.gz");
            assertThat(result).isEqualTo("tenant/t1/shared/archive.tar.gz");
        }

        @Test
        void preservesDoubleDotInMiddleOfFilename() {
            String result = StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "file..v2.txt");
            assertThat(result).isEqualTo("tenant/t1/shared/file..v2.txt");
        }

        @Test
        void rejectsSlashOnlyFilename() {
            assertThatThrownBy(() -> StoragePath.compute(StorageScope.TENANT_SHARED, "t1", null, "/"))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Sanitize {

        @Test
        void stripsDoubleSlashes() {
            assertThat(StoragePath.sanitize("tenant//t1//shared//f.txt")).isEqualTo("tenant/t1/shared/f.txt");
        }

        @Test
        void stripsLeadingSlash() {
            assertThat(StoragePath.sanitize("/tenant/t1/shared/f.txt")).isEqualTo("tenant/t1/shared/f.txt");
        }

        @Test
        void handlesNull() {
            assertThat(StoragePath.sanitize(null)).isEmpty();
        }

        @Test
        void returnsCleanPathUnchanged() {
            assertThat(StoragePath.sanitize("tenant/t1/shared/f.txt")).isEqualTo("tenant/t1/shared/f.txt");
        }

        @Test
        void handlesEmptyString() {
            assertThat(StoragePath.sanitize("")).isEmpty();
        }

        @Test
        void handlesTripleSlashes() {
            assertThat(StoragePath.sanitize("a///b")).isEqualTo("a/b");
        }

        @Test
        void preservesDotDotSegments() {
            assertThat(StoragePath.sanitize("../../etc/passwd")).isEqualTo("../../etc/passwd");
        }

        @Test
        void preservesSingleDotSegments() {
            assertThat(StoragePath.sanitize("./file.txt")).isEqualTo("./file.txt");
        }
    }

    @Nested
    class ExtractFilename {

        @Test
        void extractsFromPath() {
            assertThat(StoragePath.extractFilename("tenant/t1/shared/file.txt")).isEqualTo("file.txt");
        }

        @Test
        void returnsFilenameWithNoSlash() {
            assertThat(StoragePath.extractFilename("file.txt")).isEqualTo("file.txt");
        }

        @Test
        void handlesNull() {
            assertThat(StoragePath.extractFilename(null)).isNull();
        }

        @Test
        void handlesBlank() {
            assertThat(StoragePath.extractFilename("  ")).isEqualTo("  ");
        }

        @Test
        void handlesTrailingSlash() {
            assertThat(StoragePath.extractFilename("path/")).isEmpty();
        }
    }

    @Nested
    class Resolve {

        @TempDir
        Path tempDir;

        @Test
        void resolvesValidPath() {
            Path result = StoragePath.resolve(tempDir, "tenant/t1/shared/f.txt");
            assertThat(result.normalize().startsWith(tempDir.normalize())).isTrue();
            assertThat(result.toString()).endsWith("f.txt");
        }

        @Test
        void rejectsTraversalWithDotDot() {
            assertThatThrownBy(() -> StoragePath.resolve(tempDir, "../../etc/passwd"))
                    .isInstanceOf(PathTraversalException.class);
        }

        @Test
        void rejectsTraversalWithEmbeddedDotDot() {
            assertThatThrownBy(() -> StoragePath.resolve(tempDir, "tenant/../../../etc/passwd"))
                    .isInstanceOf(PathTraversalException.class);
        }

        @Test
        void acceptsCleanPath() {
            Path result = StoragePath.resolve(tempDir, "tenant/t1/f.txt");
            assertThat(result.normalize().startsWith(tempDir.normalize())).isTrue();
        }

        @Test
        void resolvesNestedPath() {
            Path result = StoragePath.resolve(tempDir, "tenant/t1/users/u1/deep/nested/f.txt");
            assertThat(result.normalize().startsWith(tempDir.normalize())).isTrue();
            assertThat(result.getNameCount()).isGreaterThan(tempDir.getNameCount());
        }

        @Test
        void handlesEmptyPath() {
            Path result = StoragePath.resolve(tempDir, "");
            assertThat(result.normalize()).isEqualTo(tempDir.normalize());
        }

        @Test
        void handlesNullPath() {
            Path result = StoragePath.resolve(tempDir, null);
            assertThat(result.normalize()).isEqualTo(tempDir.normalize());
        }
    }
}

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
package ai.evacortex.nyravio.imagegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ai.evacortex.nyravio.PostgresIntegrationTestBase;
import ai.evacortex.nyravio.chat.ChatThread;
import ai.evacortex.nyravio.chat.ThreadNotFoundException;
import ai.evacortex.nyravio.chat.ThreadRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.TokenClaims;
import ai.evacortex.nyravio.identity.TokenType;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.storage.FileStorageService;
import ai.evacortex.nyravio.storage.StoragePath;
import ai.evacortex.nyravio.storage.StorageScope;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantContext;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.support.TransactionTemplate;

class GeneratedImagePostgresTest extends PostgresIntegrationTestBase {
    @Autowired GeneratedImageController controller;
    @Autowired GeneratedImageRepository images;
    @Autowired ThreadRepository threads;
    @Autowired TenantRepository tenants;
    @Autowired UserRepository users;
    @Autowired FileStorageService storage;
    @Autowired TransactionTemplate transactions;

    private final String tenant = "images-" + UUID.randomUUID();
    private final String path = StoragePath.compute(StorageScope.TENANT_SHARED, tenant, null, "image.png");
    private final byte[] bytes = {1, 2, 3};
    private String user;
    private String thread;
    private String image;

    @BeforeEach
    void createImage() {
        TenantContext.set(tenant);
        tenants.save(new Tenant(tenant, "Gallery"));
        user = users.save(new User(tenant, "owner@example.test", "Owner", "unused", Role.USER)).getId();
        thread = threads.save(new ChatThread(tenant, user, "Images", null, null, null)).getId();
        storage.write(path, bytes);
        var entity = new GeneratedImage(tenant, thread, user, path, "Sunrise", "provider");
        entity.setMimeType("text/html");
        image = images.save(entity).getId();
    }

    @AfterEach
    void clear() {
        try {
            if (storage.exists(path)) storage.delete(path);
        } finally {
            TenantContext.clear();
        }
    }

    private MockHttpServletRequest request(String scope, String subject) {
        var request = new MockHttpServletRequest();
        request.setAttribute("tokenClaims", new TokenClaims(subject, scope, Role.USER, TokenType.ACCESS,
                UUID.randomUUID().toString(), Instant.now().plusSeconds(300)));
        return request;
    }

    @Test
    void accessRequiresTenantAndOwnerEvenWhenTheImageIdIsKnown() {
        var other = request(tenant, "other");
        assertThat(controller.getImage(image, new MockHttpServletRequest()).getStatusCode().value()).isEqualTo(401);
        assertThat(controller.getImage(image, request("other", user)).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.deleteImage(image, request("other", user)).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.deleteImage(image, other).getStatusCode().value()).isEqualTo(403);
        assertThatThrownBy(() -> controller.listByThread(thread, 0, 10, other))
                .isInstanceOf(ThreadNotFoundException.class);
        assertThat(controller.getImage(image, other).getStatusCode().value()).isEqualTo(404);
        assertThat(images.existsById(image)).isTrue();
        assertThat(storage.exists(path)).isTrue();
    }

    @Test
    void ownerGetsSafeHeadersAndOnlyExistingContent() {
        var owner = request(tenant, user);
        var result = controller.getImage(image, owner);
        assertThat(result.getBody()).containsExactly(bytes);
        assertThat(result.getHeaders().getContentType()).isEqualTo(MediaType.IMAGE_PNG);
        assertThat(result.getHeaders().getContentLength()).isEqualTo(bytes.length);
        assertThat(result.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(result.getHeaders().getCacheControl()).isEqualTo("private, max-age=3600");
        var page = controller.listByThread(thread, -1, 0, owner).getBody();
        assertThat(page.totalCount()).isOne();
        assertThat(page.images()).extracting(GeneratedImageDto::id).containsExactly(image);
        storage.delete(path);
        assertThat(controller.getImage(image, owner).getStatusCode().value()).isEqualTo(404);
    }

    @Test
    void enclosingTransactionDefersStorageCleanupUntilCommit() {
        transactions.executeWithoutResult(status -> {
            controller.deleteImage(image, request(tenant, user));
            images.flush();
            assertThat(storage.exists(path)).isTrue();
        });
        assertThat(images.existsById(image)).isFalse();
        assertThat(storage.exists(path)).isFalse();
    }

    @Test
    void fileDeletionFollowsMetadataCommitAndNeverRunsOnRollback() {
        var owner = request(tenant, user);
        transactions.executeWithoutResult(status -> {
            controller.deleteImage(image, owner);
            images.flush();
            assertThat(images.existsById(image)).isFalse();
            status.setRollbackOnly();
        });
        assertThat(images.existsById(image)).isTrue();
        assertThat(storage.exists(path)).isTrue();
        assertThat(controller.deleteImage(image, owner).getStatusCode().value()).isEqualTo(204);
        assertThat(images.existsById(image)).isFalse();
        assertThat(storage.exists(path)).isFalse();
        assertThat(controller.deleteImage(image, owner).getStatusCode().value()).isEqualTo(404);
    }
}

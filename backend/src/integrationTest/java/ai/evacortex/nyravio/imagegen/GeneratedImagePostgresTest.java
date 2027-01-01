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
        entity.setMimeType("image/png");
        image = images.save(entity).getId();
        jdbc.update("insert into image_cleanup(path,image_id,due_at) values (?,?,current_timestamp)", path, image);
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
        assertThat(controller.deleteImage(image, other).getStatusCode().value()).isEqualTo(404);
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
        assertThat(result.getHeaders().getCacheControl()).isEqualTo("private, no-store");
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

    @Autowired ImageRateLimiter quota;
    @Autowired ImageStorage persistence;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private ImageGenerationConfig policy(int tenantLimit, int userLimit) {
        return new ImageGenerationConfig(true, "openai", tenantLimit, userLimit, true, java.util.List.of(), 4,
                java.util.List.of("1024x1024"), "1024x1024", "medium", "", 60, 30, "1", "https://example.org", "local", "png");
    }

    @Test void onlyTheOwnerCanDistinguishAnExplicitRemovalFromAMissingFile() {
        var owner = request(tenant, user);
        var other = request(tenant, "another");
        assertThat(controller.details(image, owner).getBody().image().prompt()).isEqualTo("Sunrise");
        assertThat(controller.details(image, other).getStatusCode().value()).isEqualTo(404);
        controller.deleteImage(image, owner);
        assertThat(controller.getImage(image, owner).getStatusCode().value()).isEqualTo(410);
        assertThat(controller.details(image, owner).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.getImage(image, other).getStatusCode().value()).isEqualTo(404);
        assertThat(controller.getImage(image, request("other", user)).getStatusCode().value()).isEqualTo(404);
    }

    @Test void concurrentReservationsHaveOneWinnerAndDeletionDoesNotRefund() {
        var config = policy(1,1);
        long winners = java.util.stream.IntStream.range(0,6).parallel().filter(i -> {
            try {
                quota.reserve(tenant, user, 1, config);
                return true;
            } catch (ai.evacortex.nyravio.error.RateLimitException denied) {
                return false;
            }
        }).count();
        assertThat(winners).isOne();
        controller.deleteImage(image, request(tenant,user));
        assertThatThrownBy(() -> quota.reserve(tenant, user, 1, config))
                .isInstanceOf(ai.evacortex.nyravio.error.RateLimitException.class);
        assertThatThrownBy(() -> quota.reserve(tenant, "another", 1, config))
                .isInstanceOf(ai.evacortex.nyravio.error.RateLimitException.class);
    }

    @Test void corruptSiblingDoesNotRefundAPotentiallyBilledImage() {
        var config = policy(2, 0);
        var id = quota.reserve(tenant, user, 2, config);
        var item = new GeneratedImageData(bytes, "image/png", 1, 1, null);
        quota.received(tenant, id, new ImageGenerationResult(java.util.List.of(item), null, null, null, 2));
        assertThat(jdbc.queryForObject("""
                select count(*) from image_dispatch where id=? and state='PARTIAL' and charged=2 and received=1
                """, Integer.class, id)).isOne();
        assertThatThrownBy(() -> quota.reserve(tenant, "other", 1, config))
                .isInstanceOf(ai.evacortex.nyravio.error.RateLimitException.class);
    }

    @Test void refusalReleasesAndPartialDeliveryChargesOnlyActualCount() {
        var config = policy(0,2);
        quota.released(tenant, quota.reserve(tenant,user,2,config));
        var id = quota.reserve(tenant,user,2,config);
        var result = new ImageGenerationResult(java.util.List.of(new GeneratedImageData(bytes,"image/png",1,1,null)),0L,null,null);
        quota.received(tenant,id,result);
        assertThat(jdbc.queryForObject("select state from image_dispatch where id=?",String.class,id)).isEqualTo("PARTIAL");
        quota.reserve(tenant,user,1,config);
        assertThatThrownBy(() -> quota.reserve(tenant,user,1,config))
                .isInstanceOf(ai.evacortex.nyravio.error.RateLimitException.class);
        quota.reserve(tenant,"other",2,config);
        jdbc.update("update image_dispatch set dispatched_at=current_timestamp - interval '61 minutes' where tenant_id=?",tenant);
        quota.reserve(tenant,user,2,config);
    }

    @Test void unknownMimeIsNeverServedAsPngAndCascadesAreCleaned() {
        var entity = images.findById(image).orElseThrow();
        entity.setMimeType("text/html");
        images.saveAndFlush(entity);
        assertThat(controller.getImage(image,request(tenant,user)).getStatusCode().value()).isEqualTo(404);
        threads.deleteById(thread);
        persistence.clean();
        persistence.clean();
        assertThat(storage.exists(path)).isFalse();
    }

    @Autowired ImageAccess access;

    @Test void storedFilesAreProtectedUntilTheirConversationIsDeleted() {
        var request = new ImageGenerationServiceRequest("test", null, null, null, 1, tenant, user, thread,
                null, policy(0,0), null, null);
        var result = new ImageGenerationResult(java.util.List.of(new GeneratedImageData(bytes,"image/png",1,1,null)));
        var saved = persistence.save(request,result,quota.reserve(tenant,user,1,policy(0,0)),"1024x1024","auto");
        var item = images.findById(saved.entries().getFirst().imageId()).orElseThrow();
        persistence.clean();
        assertThat(storage.exists(item.getStorageReference())).isTrue();
        threads.deleteById(thread);
        persistence.clean();
        assertThat(storage.exists(item.getStorageReference())).isFalse();
    }

    @Test void failedWritesAndMetadataRollbackHaveRetryableCleanup() {
        var request = new ImageGenerationServiceRequest("test", null, null, null, 2, tenant, user, thread,
                null, policy(0,0), null, null);
        var item = new GeneratedImageData(bytes,"image/png",1,1,null);
        var result = new ImageGenerationResult(java.util.List.of(item,item));
        for (int failAt : new int[]{1,2,3}) {
            var files = org.mockito.Mockito.mock(FileStorageService.class);
            var written = new java.util.HashSet<String>();
            org.mockito.Mockito.when(files.write(org.mockito.ArgumentMatchers.anyString(),
                    org.mockito.ArgumentMatchers.any())).thenAnswer(call -> {
                written.add(call.getArgument(0));
                if (written.size() == failAt) throw new IllegalStateException();
                return null;
            });
            org.mockito.Mockito.when(files.exists(org.mockito.ArgumentMatchers.anyString()))
                    .thenAnswer(call -> written.contains((String) call.getArgument(0)));
            var store = new ImageStorage(images,jdbc,files,transactions,access);
            long before = images.count();
            // Oversized dispatch identifier forces a database failure after both writes.
            assertThatThrownBy(() -> store.save(request,result,"x".repeat(37),"1024x1024","auto"))
                    .isInstanceOf(ImageGenerationException.class);
            assertThat(images.count()).isEqualTo(before);
            assertThat(written).hasSize(Math.min(2,failAt));
            for (var staged : written) {
                assertThat(jdbc.update("update image_cleanup set due_at=current_timestamp where path=?",staged)).isOne();
            }
            org.mockito.Mockito.when(files.delete(org.mockito.ArgumentMatchers.anyString()))
                    .thenAnswer(call -> written.remove((String) call.getArgument(0)));
            store.clean();
            store.clean();
            assertThat(written).isEmpty();
        }
    }
}

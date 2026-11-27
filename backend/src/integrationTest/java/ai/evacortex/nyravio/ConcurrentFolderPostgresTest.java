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
package ai.evacortex.nyravio;

import static org.assertj.core.api.Assertions.assertThat;

import ai.evacortex.nyravio.folder.Folder;
import ai.evacortex.nyravio.folder.FolderLimitExceededException;
import ai.evacortex.nyravio.folder.FolderMember;
import ai.evacortex.nyravio.folder.FolderMemberRepository;
import ai.evacortex.nyravio.folder.FolderRepository;
import ai.evacortex.nyravio.folder.FolderService;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.Tenant;
import ai.evacortex.nyravio.tenant.TenantRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * TEST-01: Concurrent folder operations against real PostgreSQL.
 *
 * <p>No {@code @Transactional} on test methods — each thread gets its own
 * transaction from the service layer. The DB UNIQUE constraints and
 * transaction isolation enforce consistency.
 */
class ConcurrentFolderPostgresTest extends PostgresIntegrationTestBase {

    @Autowired private TenantRepository tenantRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private FolderService folderService;
    @Autowired private FolderRepository folderRepository;
    @Autowired private FolderMemberRepository memberRepository;
    @Autowired private TransactionTemplate transactionTemplate;

    @Test
    void concurrentFolderCreationProducesConsistentCount() throws Exception {
        String tenantId = "cf-" + UUID.randomUUID().toString().substring(0, 8);
        String ownerId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "CF Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "cf@test.com", "CFUser", "$2a$04$dummy", Role.USER));
            return user.getId();
        });

        int threadCount = 15;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger successes = new AtomicInteger();
        AtomicInteger limitErrors = new AtomicInteger();
        AtomicInteger otherErrors = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();

            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        folderService.createFolder(
                                tenantId, ownerId,
                                "Folder-" + idx, null, idx);
                        successes.incrementAndGet();
                    } catch (FolderLimitExceededException e) {
                        limitErrors.incrementAndGet();
                    } catch (Exception e) {
                        otherErrors.incrementAndGet();
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        // All threads should have completed
        assertThat(successes.get() + limitErrors.get() + otherErrors.get())
                .isEqualTo(threadCount);

        // The actual folder count should match the success count
        long actualCount = folderRepository.countByTenantIdAndOwnerId(tenantId, ownerId);
        assertThat(actualCount)
                .as("Folder count should match successful creations")
                .isEqualTo(successes.get());

        // Folder names should be unique (no duplicates from race conditions)
        List<Folder> folders = folderRepository.findAllByTenantIdAndOwnerId(tenantId, ownerId);
        Set<String> names = folders.stream().map(Folder::getName).collect(Collectors.toSet());
        assertThat(names).as("All folder names should be unique").hasSize(folders.size());
    }

    @Test
    void concurrentItemMovesEnforceSingleParentRule() throws Exception {
        String tenantId = "cim-" + UUID.randomUUID().toString().substring(0, 8);
        String ownerId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "CIM Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "cim@test.com", "CIMUser", "$2a$04$dummy", Role.USER));
            return user.getId();
        });

        // Create 5 folders
        List<String> folderIds = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            String folderId = transactionTemplate.execute(status -> {
                Folder f = folderService.createFolder(tenantId, ownerId, "Target-" + idx, null, idx);
                return f.getId();
            });
            folderIds.add(folderId);
        }

        String itemId = "thread-" + UUID.randomUUID().toString().substring(0, 8);
        int threadCount = folderIds.size();
        CyclicBarrier barrier = new CyclicBarrier(threadCount);
        AtomicInteger moveSuccesses = new AtomicInteger();
        AtomicInteger moveFailures = new AtomicInteger();

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();

            // 5 threads try to add the same item to 5 different folders simultaneously
            for (int i = 0; i < threadCount; i++) {
                final String folderId = folderIds.get(i);
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        folderService.addItem(folderId, tenantId, ownerId, "thread", itemId);
                        moveSuccesses.incrementAndGet();
                    } catch (Exception e) {
                        // Constraint violations are expected for concurrent cross-folder adds
                        moveFailures.incrementAndGet();
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        // All threads should have completed
        assertThat(moveSuccesses.get() + moveFailures.get()).isEqualTo(threadCount);

        // At least one thread must succeed; the rest fail on constraint violation
        assertThat(moveSuccesses.get())
                .as("At least one concurrent move should succeed")
                .isGreaterThanOrEqualTo(1);

        // The item should exist in exactly one folder (single-parent rule)
        long memberCount = 0;
        String winnerFolderId = null;
        for (String folderId : folderIds) {
            if (memberRepository.findByFolderIdAndItemId(folderId, itemId).isPresent()) {
                memberCount++;
                winnerFolderId = folderId;
            }
        }

        assertThat(memberCount)
                .as("Item should be in exactly one folder (single-parent UNIQUE constraint)")
                .isEqualTo(1);
        assertThat(winnerFolderId).isNotNull();

        // Verify the winning member has correct owner, resource type, and tenant
        FolderMember winner = memberRepository.findByFolderIdAndItemId(winnerFolderId, itemId)
                .orElseThrow();
        assertThat(winner.getOwnerId())
                .as("Winning member must have the correct owner")
                .isEqualTo(ownerId);
        assertThat(winner.getItemType())
                .as("Winning member must have the correct resource type")
                .isEqualTo("thread");
        assertThat(winner.getTenantId())
                .as("Winning member must have the correct tenant")
                .isEqualTo(tenantId);
    }

    @Test
    void concurrentAddAndRemoveLeavesConsistentMemberCount() throws Exception {
        String tenantId = "car-" + UUID.randomUUID().toString().substring(0, 8);
        String ownerId = transactionTemplate.execute(status -> {
            Tenant tenant = tenantRepository.save(new Tenant(tenantId, "CAR Test"));
            User user = userRepository.save(new User(
                    tenant.getId(), "car@test.com", "CARUser", "$2a$04$dummy", Role.USER));
            return user.getId();
        });

        String folderId = transactionTemplate.execute(status -> {
            Folder f = folderService.createFolder(tenantId, ownerId, "Target", null, 0);
            return f.getId();
        });

        // Pre-add some items
        for (int i = 0; i < 10; i++) {
            final int idx = i;
            transactionTemplate.execute(status -> {
                folderService.addItem(folderId, tenantId, ownerId, "thread", "item-" + idx);
                return null;
            });
        }

        int threadCount = 10;
        CyclicBarrier barrier = new CyclicBarrier(threadCount);

        try (ExecutorService executor = Executors.newFixedThreadPool(threadCount)) {
            List<Future<?>> futures = new ArrayList<>();

            // 5 threads: add new items
            for (int i = 10; i < 15; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        folderService.addItem(folderId, tenantId, ownerId, "thread", "item-" + idx);
                    } catch (Exception e) {
                        // ignored — concurrent adds may conflict
                    }
                }));
            }

            // 5 threads: remove existing items
            for (int i = 0; i < 5; i++) {
                final int idx = i;
                futures.add(executor.submit(() -> {
                    try {
                        barrier.await(10, TimeUnit.SECONDS);
                        folderService.removeItem(folderId, tenantId, ownerId, "thread", "item-" + idx);
                    } catch (Exception e) {
                        // ignored
                    }
                }));
            }

            for (Future<?> f : futures) {
                f.get(30, TimeUnit.SECONDS);
            }
        }

        // The count should be internally consistent: DB member count matches actual members
        long dbCount = memberRepository.countByFolderId(folderId);
        List<FolderMember> members = memberRepository.findAllByFolderIdOrderByPositionAscAddedAtAsc(folderId);

        assertThat(dbCount)
                .as("Member count should match actual member list size")
                .isEqualTo(members.size());

        // Verify correct owner, resource type, and tenant on every member
        for (FolderMember m : members) {
            assertThat(m.getOwnerId())
                    .as("Member '%s' must have the correct owner", m.getItemId())
                    .isEqualTo(ownerId);
            assertThat(m.getItemType())
                    .as("Member '%s' must have the correct resource type", m.getItemId())
                    .isEqualTo("thread");
            assertThat(m.getTenantId())
                    .as("Member '%s' must have the correct tenant", m.getItemId())
                    .isEqualTo(tenantId);
        }

        // No phantom items — all remaining items must be from the known set (0..14)
        Set<String> knownItems = IntStream.range(0, 15)
                .mapToObj(i -> "item-" + i)
                .collect(Collectors.toSet());
        Set<String> actualItemIds = members.stream()
                .map(FolderMember::getItemId)
                .collect(Collectors.toSet());
        assertThat(actualItemIds)
                .as("No phantom items should be present")
                .isSubsetOf(knownItems);

        // Items 5-9 were never touched by any concurrent thread and must still be present
        for (int i = 5; i < 10; i++) {
            assertThat(memberRepository.findByFolderIdAndItemId(folderId, "item-" + i))
                    .as("Untouched item-%d should still be present", i)
                    .isPresent();
        }
    }
}

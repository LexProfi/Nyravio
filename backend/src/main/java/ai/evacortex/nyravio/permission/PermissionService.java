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
package ai.evacortex.nyravio.permission;

import ai.evacortex.nyravio.group.GroupMemberRepository;
import ai.evacortex.nyravio.identity.Role;
import ai.evacortex.nyravio.identity.User;
import ai.evacortex.nyravio.identity.UserRepository;
import ai.evacortex.nyravio.tenant.TenantContext;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

@Service("perm")
public class PermissionService {

    private static final Logger log = LoggerFactory.getLogger(PermissionService.class);

    private static final Map<Role, Set<Permission>> ROLE_DEFAULTS;

    static {
        ROLE_DEFAULTS = new EnumMap<>(Role.class);
        ROLE_DEFAULTS.put(Role.USER, EnumSet.of(Permission.READ_MODELS));
        ROLE_DEFAULTS.put(Role.ADMIN, EnumSet.of(
                Permission.READ_MODELS, Permission.WRITE_MODELS,
                Permission.READ_USERS, Permission.MANAGE_USERS, Permission.DELETE_USERS,
                Permission.MANAGE_GROUPS, Permission.MANAGE_INTEGRATIONS));
        ROLE_DEFAULTS.put(Role.SYSTEM_ADMIN, EnumSet.allOf(Permission.class));
    }

    private final UserRepository userRepository;
    private final GroupMemberRepository groupMemberRepository;
    private final PermissionGrantRepository permissionGrantRepository;
    private final Duration cacheTtl;
    private final int maxCacheEntries;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();
    /** Incremented on each invalidation; prevents a stale resolve() from overwriting a concurrent invalidation. */
    private final AtomicLong cacheGeneration = new AtomicLong(0);

    public PermissionService(UserRepository userRepository,
                             GroupMemberRepository groupMemberRepository,
                             PermissionGrantRepository permissionGrantRepository,
                             PermissionProperties permissionProperties) {
        this.userRepository = userRepository;
        this.groupMemberRepository = groupMemberRepository;
        this.permissionGrantRepository = permissionGrantRepository;
        this.cacheTtl = Duration.ofSeconds(permissionProperties.cacheTtlSeconds());
        this.maxCacheEntries = permissionProperties.maxCacheEntries();
    }

    public boolean has(Authentication authentication, String permissionName) {
        if (authentication == null || !authentication.isAuthenticated()) {
            return false;
        }
        String userId = authentication.getName();
        String tenantId = TenantContext.require();
        Permission permission;
        try {
            permission = Permission.valueOf(permissionName);
        } catch (IllegalArgumentException e) {
            log.error("Unknown permission name in authorization check: {}", permissionName);
            return false;
        }
        Set<Permission> effective = getEffective(tenantId, userId);
        return effective.contains(permission);
    }

    /** Maximum retries when concurrent invalidation races with resolve(). */
    private static final int MAX_RESOLVE_RETRIES = 3;

    public Set<Permission> getEffective(String tenantId, String userId) {
        String cacheKey = tenantId + ":" + userId;
        CacheEntry entry = cache.get(cacheKey);
        if (entry != null && !entry.isExpired()) {
            return Collections.unmodifiableSet(entry.permissions);
        }

        for (int attempt = 0; attempt < MAX_RESOLVE_RETRIES; attempt++) {
            long genBefore = cacheGeneration.get();
            Set<Permission> resolved = resolve(tenantId, userId);

            // If generation changed during resolve(), the data may be stale
            // (read pre-commit DB state while a concurrent writer already
            // committed and invalidated). Retry with fresh DB state.
            if (cacheGeneration.get() != genBefore) {
                continue;
            }

            CacheEntry result = cache.compute(cacheKey, (k, existing) -> {
                if (existing != null && !existing.isExpired()) return existing;
                // Double-check generation inside compute to close the race between
                // the outer check and the atomic map update.
                if (cacheGeneration.get() != genBefore) return existing;
                return new CacheEntry(resolved, Instant.now().plus(cacheTtl));
            });
            enforceCacheBounds();
            return Collections.unmodifiableSet(result != null ? result.permissions : resolved);
        }

        // Exhausted retries — resolve once more without caching.
        // This path is rare: requires sustained concurrent invalidation.
        log.debug("Permission resolve retries exhausted for {}:{}, returning uncached result",
                tenantId, userId);
        return Collections.unmodifiableSet(resolve(tenantId, userId));
    }

    private void enforceCacheBounds() {
        if (cache.size() <= maxCacheEntries) return;
        evictExpired();
        if (cache.size() <= maxCacheEntries) return;
        evictOldest();
    }

    @Scheduled(fixedDelay = 120_000)
    void evictExpired() {
        cache.entrySet().removeIf(e -> e.getValue().isExpired());
    }

    private void evictOldest() {
        cache.entrySet().stream()
                .sorted((a, b) -> a.getValue().expiresAt().compareTo(b.getValue().expiresAt()))
                .limit(Math.max(1, cache.size() - maxCacheEntries + 1))
                .map(Map.Entry::getKey)
                .toList()
                .forEach(cache::remove);
    }

    public static Set<Permission> defaultsForRole(Role role) {
        Set<Permission> defaults = ROLE_DEFAULTS.get(role);
        return defaults != null ? EnumSet.copyOf(defaults) : EnumSet.noneOf(Permission.class);
    }

    public void invalidate(String tenantId, String userId) {
        cacheGeneration.incrementAndGet();
        cache.remove(tenantId + ":" + userId);
    }

    public void invalidateAll() {
        cacheGeneration.incrementAndGet();
        cache.clear();
    }

    private Set<Permission> resolve(String tenantId, String userId) {
        User user = userRepository.findById(userId).orElse(null);
        if (user == null || !user.getTenantId().equals(tenantId)) {
            return EnumSet.noneOf(Permission.class);
        }

        EnumSet<Permission> effective = EnumSet.copyOf(defaultsForRole(user.getRole()));

        List<String> groupIds = groupMemberRepository.findGroupIdsByUserIdAndTenantId(userId, tenantId);

        if (!groupIds.isEmpty()) {
            List<PermissionGrant> groupGrants = permissionGrantRepository
                    .findAllByTenantIdAndGranteeTypeAndGranteeIdIn(
                            tenantId, GranteeType.GROUP, groupIds);
            for (PermissionGrant grant : groupGrants) {
                if (grant.getGrantType() == GrantType.GRANT) {
                    effective.add(grant.getPermission());
                }
            }
        }

        List<PermissionGrant> userGrants = permissionGrantRepository
                .findAllByTenantIdAndGranteeTypeAndGranteeId(
                        tenantId, GranteeType.USER, userId);
        for (PermissionGrant grant : userGrants) {
            if (grant.getGrantType() == GrantType.GRANT) {
                effective.add(grant.getPermission());
            } else if (grant.getGrantType() == GrantType.DENY) {
                effective.remove(grant.getPermission());
            }
        }

        return effective;
    }

    private record CacheEntry(Set<Permission> permissions, Instant expiresAt) {
        boolean isExpired() {
            return Instant.now().isAfter(expiresAt);
        }
    }
}
